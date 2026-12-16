package cn.nukkit.level.format.modernanvil;

import cn.nukkit.MockServer;
import cn.nukkit.Player;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityFlowerPot;
import cn.nukkit.item.Item;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.DimensionEnum;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.modernanvil.mapping.BlockNeighborhood;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockState;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.math.Vector3;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.nbt.tag.Tag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Java {@code potted_*} blocks survive the anvil round trip as Bedrock flower pots plus FlowerPot
 * block entities, in both the modern and the 1.13–1.17 section layouts.
 * <p>
 * Java 的 {@code potted_*} 花盆在现代与 1.13–1.17 两种 section 布局下往返后，都会变成 Bedrock
 * 花盆方块加 FlowerPot 方块实体。
 */
class AnvilPottedPlantTest {

    private static final int CELLS = 4096;

    @BeforeAll
    static void initServer() {
        MockServer.init();
        // Production registers this in Server.registerBlockEntities(); MockServer does not.
        BlockEntity.registerBlockEntity(BlockEntity.FLOWER_POT, BlockEntityFlowerPot.class);
    }

    @Test
    void modernPotIsReadBackAsABlockEntityAndSavedAsPottedState() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(0, 0,
                modernSection(0, "minecraft:potted_oak_sapling", 0, 0, 0)));

        assertEquals(BlockID.FLOWER_POT_BLOCK, chunk.getBlockId(0, 0, 0));
        assertEquals(1, chunk.getBlockData(0, 0, 0), "Bedrock marks a filled pot with meta 1");

        chunk.initChunk();
        BlockEntityFlowerPot flowerPot = onlyFlowerPot(chunk);
        assertEquals(6, flowerPot.namedTag.getShort("item"));
        assertEquals(0, flowerPot.namedTag.getInt("data"));

        byte[] binary = chunk.toFastBinary();
        CompoundTag saved = read(binary);
        assertTrue(paletteContains(saved, 0, "minecraft:potted_oak_sapling"));
        ListTag<CompoundTag> tiles = saved.getCompound(Chunk.SIDECAR)
                .getList("TileEntities", CompoundTag.class);
        assertEquals(1, tiles.size());
        assertEquals(BlockEntity.FLOWER_POT, tiles.get(0).getString("id"));

        Chunk reloaded = Chunk.fromFastBinary(binary, provider);
        assertNotNull(reloaded);
        reloaded.initChunk();
        assertEquals(1, reloaded.getBlockEntities().size());
        assertEquals(6, onlyFlowerPot(reloaded).namedTag.getShort("item"));
    }

    @Test
    void emptyPotGetsAnEmptyBlockEntityAndIsSavedAsFlowerPot() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(0, 0,
                modernSection(0, "minecraft:flower_pot", 0, 0, 0)));

        assertEquals(BlockID.FLOWER_POT_BLOCK, chunk.getBlockId(0, 0, 0));
        assertEquals(0, chunk.getBlockData(0, 0, 0));

        chunk.initChunk();
        assertEquals(0, onlyFlowerPot(chunk).namedTag.getShort("item"));

        assertTrue(paletteContains(read(chunk.toFastBinary()), 0, "minecraft:flower_pot"));
    }

    @Test
    void unknownPottedNameKeepsThePotAndLogsOnce() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(0, 0,
                modernSection(0, "minecraft:potted_not_a_plant", 0, 0, 0)));

        assertEquals(BlockID.FLOWER_POT_BLOCK, chunk.getBlockId(0, 0, 0));
        assertEquals(0, chunk.getBlockData(0, 0, 0));

        chunk.initChunk();
        assertEquals(0, onlyFlowerPot(chunk).namedTag.getShort("item"));
        assertTrue(paletteContains(read(chunk.toFastBinary()), 0, "minecraft:flower_pot"));
    }

    @Test
    void placingAPlantIntoAnEmptyPotSavesThePottedState() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Level level = provider.getLevel();
        Chunk chunk = decode(provider, modernChunk(0, 0,
                modernSection(0, "minecraft:flower_pot", 0, 0, 0)));
        chunk.initChunk();
        BlockEntityFlowerPot flowerPot = onlyFlowerPot(chunk);

        Block block = Block.get(BlockID.FLOWER_POT_BLOCK, 0);
        block.setLevel(level);
        block.setComponents(0, 0, 0);
        when(level.getBlockEntity(any(Vector3.class))).thenReturn(flowerPot);
        Player player = mock(Player.class);
        when(player.isCreative()).thenReturn(true);

        assertTrue(block.onActivate(Item.get(BlockID.RED_FLOWER, 0), player));
        assertEquals(38, flowerPot.namedTag.getShort("item"));
        // The Bedrock data bit is not what the save path reads; the live block entity is.
        assertTrue(paletteContains(read(chunk.toFastBinary()), 0, "minecraft:potted_poppy"));
    }

    @Test
    void uninitializedChunkStillSavesTheDecodedPottedState() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(0, 0,
                modernSection(0, "minecraft:potted_oak_sapling", 0, 0, 0)));
        assertFalse(chunk.isInitialized());

        CompoundTag saved = read(chunk.toFastBinary());
        assertTrue(paletteContains(saved, 0, "minecraft:potted_oak_sapling"));
        assertFalse(paletteContains(saved, 0, "minecraft:flower_pot"));
    }

    @Test
    void overworldNegativeSectionKeepsThePotAtWorldY() throws Exception {
        DimensionData overworld = DimensionEnum.OVERWORLD.getDimensionData();
        LevelProvider provider = provider(overworld);
        Chunk chunk = decode(provider, modernChunk(0, 0,
                modernSection(-4, "minecraft:potted_oak_sapling", 0, 0, 0)));

        assertEquals(BlockID.FLOWER_POT_BLOCK, chunk.getBlockId(0, -64, 0));
        assertEquals(1, chunk.getBlockData(0, -64, 0));

        chunk.initChunk();
        assertEquals(-64, onlyFlowerPot(chunk).getFloorY());

        byte[] binary = chunk.toFastBinary();
        assertTrue(paletteContains(read(binary), -4, "minecraft:potted_oak_sapling"));

        Chunk reloaded = Chunk.fromFastBinary(binary, provider);
        assertNotNull(reloaded);
        reloaded.initChunk();
        assertEquals(-64, onlyFlowerPot(reloaded).getFloorY());
    }

    @Test
    void sectionCodecKeepsThePlantAndLetsTheChunkOverrideTheJavaState() {
        int[] biomes = new int[ChunkSection.BIOME_CELLS];
        ChunkSection section = ChunkSection.fromNbt(
                modernSection(0, "minecraft:potted_oak_sapling", 0, 0, 0),
                JeBlockMapper.get(), true, biomes);

        assertEquals(BlockID.FLOWER_POT_BLOCK, section.getBlockId(0, 0, 0));
        assertEquals(1, section.getBlockData(0, 0, 0));
        assertEquals(Map.of(ChunkSection.cellIndex(0, 0, 0), "minecraft:oak_sapling"),
                section.getPottedPlants());

        CompoundTag overridden = section.toNbt(JeBlockMapper.get(), biomes, BlockNeighborhood.NONE,
                Chunk.DATA_VERSION,
                Map.of(ChunkSection.cellIndex(0, 0, 0),
                        new JeBlockState("minecraft:potted_oak_sapling", Map.of())));
        assertTrue(sectionPaletteContains(overridden, "minecraft:potted_oak_sapling"));
        assertFalse(sectionPaletteContains(overridden, "minecraft:flower_pot"));

        CompoundTag plain = section.toNbt(JeBlockMapper.get(), biomes, BlockNeighborhood.NONE,
                Chunk.DATA_VERSION);
        assertTrue(sectionPaletteContains(plain, "minecraft:flower_pot"));
        assertFalse(sectionPaletteContains(plain, "minecraft:potted_oak_sapling"));
    }

    @Test
    void synthesizedFlowerPotsAreCappedPerChunk() {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        JeBlockState potted = new JeBlockState("minecraft:potted_oak_sapling", Map.of());
        CompoundTag section = new CompoundTag().putByte("Y", (byte) 0)
                .putCompound("block_states", new CompoundTag()
                        .putList(new ListTag<CompoundTag>("palette", List.of(potted.toNbt(true)))));
        Chunk chunk = decode(provider, modernChunk(0, 0, section));

        chunk.initChunk();

        assertEquals(Chunk.MAX_SYNTHESIZED_FLOWER_POTS, chunk.getBlockEntities().size());
    }

    @Test
    void legacyOne13SectionIsUpgradedToPottedState() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, legacyChunk(0, 0, legacySection(0, "minecraft:potted_oak_sapling")));

        assertEquals(BlockID.FLOWER_POT_BLOCK, chunk.getBlockId(0, 0, 0));
        assertEquals(1, chunk.getBlockData(0, 0, 0));

        chunk.initChunk();
        assertEquals(6, onlyFlowerPot(chunk).namedTag.getShort("item"));
        assertTrue(paletteContains(read(chunk.toFastBinary()), 0, "minecraft:potted_oak_sapling"));
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    private static LevelProvider provider(DimensionData dimension) {
        Level level = mock(Level.class);
        lenient().when(level.getDimensionData()).thenReturn(dimension);
        lenient().when(level.getServer()).thenReturn(MockServer.get());
        lenient().when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
        LevelProvider provider = mock(LevelProvider.class);
        lenient().when(provider.getLevel()).thenReturn(level);
        lenient().when(provider.getMinBlockY()).thenReturn(dimension.getMinHeight());
        return provider;
    }

    private static Chunk decode(LevelProvider provider, CompoundTag root) {
        Chunk chunk = new Chunk(provider, root);
        assertNotNull(chunk);
        return chunk;
    }

    private static CompoundTag read(byte[] binary) throws Exception {
        return NBTIO.read(new ByteArrayInputStream(binary), ByteOrder.BIG_ENDIAN);
    }

    private static BlockEntityFlowerPot onlyFlowerPot(Chunk chunk) {
        Collection<BlockEntity> entities = chunk.getBlockEntities().values();
        assertEquals(1, entities.size(), "exactly one flower pot block entity");
        BlockEntity entity = entities.iterator().next();
        assertInstanceOf(BlockEntityFlowerPot.class, entity);
        return (BlockEntityFlowerPot) entity;
    }

    private static CompoundTag modernChunk(int x, int z, CompoundTag... sections) {
        ListTag<CompoundTag> list = new ListTag<>("sections");
        list.setAll(new ArrayList<>(List.of(sections)));
        return new CompoundTag()
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", x)
                .putInt("zPos", z)
                .putString("status", "minecraft:full")
                .putList(list);
    }

    /** A modern section with an air + potted palette and one non-zero cell. */
    private static CompoundTag modernSection(int sectionY, String pottedName, int x, int y, int z) {
        int[] entries = new int[CELLS];
        entries[(y << 8) | (z << 4) | x] = 1;
        CompoundTag section = new CompoundTag().putByte("Y", (byte) sectionY);
        section.putCompound("block_states", jeBlockStates(
                new JeBlockState[]{JeBlockState.AIR, new JeBlockState(pottedName, Map.of())}, entries, true));
        return section;
    }

    private static CompoundTag jeBlockStates(JeBlockState[] palette, int[] entries, boolean renamedFields) {
        ListTag<CompoundTag> paletteTag = new ListTag<>("palette");
        for (JeBlockState state : palette) {
            paletteTag.add(state.toNbt(renamedFields));
        }
        BitStorage storage = new BitStorage(BitStorage.bitsFor(palette.length, 4), CELLS);
        for (int i = 0; i < entries.length; i++) {
            storage.set(i, entries[i]);
        }
        return new CompoundTag().putList(paletteTag).putLongArray("data", storage.getData());
    }

    private static CompoundTag legacyChunk(int x, int z, CompoundTag section) {
        CompoundTag level = new CompoundTag("Level")
                .putInt("xPos", x)
                .putInt("zPos", z)
                .putString("Status", "minecraft:full");
        ListTag<CompoundTag> sections = new ListTag<>("Sections");
        sections.add(section);
        level.putList(sections);
        return new CompoundTag().putInt("DataVersion", 1631).putCompound("Level", level);
    }

    /** 1.13–1.17 section: {@code Palette}/{@code BlockStates}, no value spanning two longs. */
    private static CompoundTag legacySection(int sectionY, String pottedName) {
        JeBlockState[] palette = {JeBlockState.AIR, new JeBlockState(pottedName, Map.of())};
        ListTag<CompoundTag> paletteTag = new ListTag<>("Palette");
        for (JeBlockState state : palette) {
            paletteTag.add(state.toNbt());
        }
        BitStorage storage = new BitStorage(4, CELLS);
        storage.set(0, 1);
        return new CompoundTag()
                .putByte("Y", (byte) sectionY)
                .putList(paletteTag)
                .putLongArray("BlockStates", storage.getData());
    }

    private static boolean paletteContains(CompoundTag root, int sectionY, String name) {
        for (CompoundTag section : root.getList("sections", CompoundTag.class).getAll()) {
            if (section.getByte("Y") == sectionY && sectionPaletteContains(section, name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean sectionPaletteContains(CompoundTag section, String name) {
        for (Tag tag : section.getCompound("block_states").getList("palette").getAll()) {
            String entryName = "";
            if (tag instanceof StringTag stringTag) {
                entryName = stringTag.data;
            } else if (tag instanceof CompoundTag compoundTag) {
                entryName = compoundTag.getString("id");
                if (entryName.isEmpty()) {
                    entryName = compoundTag.getString("Name");
                }
            }
            if (name.equals(entryName)) {
                return true;
            }
        }
        return false;
    }
}
