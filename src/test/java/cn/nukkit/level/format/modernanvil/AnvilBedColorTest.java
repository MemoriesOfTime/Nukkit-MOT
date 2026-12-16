package cn.nukkit.level.format.modernanvil;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBed;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockState;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.utils.DyeColor;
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
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Java colored beds keep their color as Bedrock {@code bed} + Bed block entity, and a live Bed
 * entity's color is written back to the {@code *_bed} block name on save.
 * <p>
 * Java 彩色床以 Bedrock {@code bed} + Bed 方块实体保留颜色；保存时活动 Bed 实体的颜色写回
 * {@code *_bed} 方块名。
 */
class AnvilBedColorTest {

    private static final int CELLS = 4096;

    @BeforeAll
    static void initServer() {
        MockServer.init();
        // Production registers this in Server.registerBlockEntities(); MockServer does not.
        BlockEntity.registerBlockEntity(BlockEntity.BED, BlockEntityBed.class);
    }

    @Test
    void coloredBedIsReadAsABedEntityAndSavedWithItsColor() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(0, 0, bedSection(0, "minecraft:red_bed")));

        assertEquals(BlockID.BED_BLOCK, chunk.getBlockId(0, 0, 0));

        chunk.initChunk();
        BlockEntityBed bed = onlyBed(chunk);
        assertEquals(DyeColor.RED.getWoolData(), bed.color);

        byte[] binary = chunk.toFastBinary();
        CompoundTag saved = read(binary);
        assertTrue(paletteContains(saved, 0, "minecraft:red_bed"));
        ListTag<CompoundTag> tiles = saved.getCompound(Chunk.SIDECAR)
                .getList("TileEntities", CompoundTag.class);
        assertEquals(1, tiles.size());
        assertEquals(BlockEntity.BED, tiles.get(0).getString("id"));

        Chunk reloaded = Chunk.fromFastBinary(binary, provider);
        assertNotNull(reloaded);
        reloaded.initChunk();
        assertEquals(DyeColor.RED.getWoolData(), onlyBed(reloaded).color);
    }

    @Test
    void liveBedColorChangeIsWrittenBack() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(0, 0, bedSection(0, "minecraft:red_bed")));
        chunk.initChunk();
        BlockEntityBed bed = onlyBed(chunk);
        bed.color = DyeColor.BLUE.getWoolData();

        CompoundTag saved = read(chunk.toFastBinary());
        assertTrue(paletteContains(saved, 0, "minecraft:blue_bed"));
        assertFalse(paletteContains(saved, 0, "minecraft:red_bed"));
    }

    @Test
    void uninitializedChunkKeepsTheDecodedBedColor() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(0, 0, bedSection(0, "minecraft:light_blue_bed")));
        assertFalse(chunk.isInitialized());

        CompoundTag saved = read(chunk.toFastBinary());
        assertTrue(paletteContains(saved, 0, "minecraft:light_blue_bed"));
        assertFalse(paletteContains(saved, 0, "minecraft:white_bed"));
    }

    @Test
    void strawBedKeepsItsOwnBlockAndGetsNoBedEntity() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(0, 0, bedSection(0, "minecraft:straw_bed")));

        assertEquals(BlockID.STRAW_BED, chunk.getBlockId(0, 0, 0));
        chunk.initChunk();
        assertTrue(chunk.getBlockEntities().isEmpty());
        assertTrue(paletteContains(read(chunk.toFastBinary()), 0, "minecraft:straw_bed"));
    }

    @Test
    void everyDyeColorRoundTripsThroughTheBedEntity() throws Exception {
        for (DyeColor color : DyeColor.values()) {
            String name = color.getName().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
            LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
            Chunk chunk = decode(provider, modernChunk(0, 0, bedSection(0, "minecraft:" + name + "_bed")));
            chunk.initChunk();

            assertEquals(color.getWoolData(), onlyBed(chunk).color, name);
            assertTrue(paletteContains(read(chunk.toFastBinary()), 0, "minecraft:" + name + "_bed"), name);
        }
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

    private static BlockEntityBed onlyBed(Chunk chunk) {
        Collection<BlockEntity> entities = chunk.getBlockEntities().values();
        assertEquals(1, entities.size(), "exactly one bed block entity");
        BlockEntity entity = entities.iterator().next();
        assertInstanceOf(BlockEntityBed.class, entity);
        return (BlockEntityBed) entity;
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

    /** A modern section with an air + bed palette and one non-zero cell. */
    private static CompoundTag bedSection(int sectionY, String bedName) {
        JeBlockState bed = new JeBlockState(bedName,
                Map.of("facing", "north", "occupied", "false", "part", "foot"));
        int[] entries = new int[CELLS];
        entries[0] = 1;
        CompoundTag section = new CompoundTag().putByte("Y", (byte) sectionY);
        section.putCompound("block_states", jeBlockStates(
                new JeBlockState[]{JeBlockState.AIR, bed}, entries));
        return section;
    }

    private static CompoundTag jeBlockStates(JeBlockState[] palette, int[] entries) {
        ListTag<CompoundTag> paletteTag = new ListTag<>("palette");
        for (JeBlockState state : palette) {
            paletteTag.add(state.toNbt(true));
        }
        BitStorage storage = new BitStorage(BitStorage.bitsFor(palette.length, 4), CELLS);
        for (int i = 0; i < entries.length; i++) {
            storage.set(i, entries[i]);
        }
        return new CompoundTag().putList(paletteTag).putLongArray("data", storage.getData());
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
