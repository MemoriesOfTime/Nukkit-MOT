package cn.nukkit.level.format.modernanvil;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityBanner;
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
import cn.nukkit.utils.BannerPattern;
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
 * Java colored banners keep their color in the block name and their patterns in the banner block
 * entity; both are bridged to Bedrock's shared banner block plus Banner block entity.
 * <p>
 * Java 彩色旗帜的颜色在方块名里、图案在方块实体里；两者都桥接到 Bedrock 共享的旗帜方块和 Banner
 * 方块实体。
 */
class AnvilBannerTest {

    private static final int CELLS = 4096;

    @BeforeAll
    static void initServer() {
        MockServer.init();
        // Production registers this in Server.registerBlockEntities(); MockServer does not.
        BlockEntity.registerBlockEntity(BlockEntity.BANNER, BlockEntityBanner.class);
    }

    @Test
    void coloredBannerAndItsPatternsAreBridged() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        ListTag<CompoundTag> blockEntities = new ListTag<>("block_entities");
        blockEntities.add(jeBanner(0, 0, 0,
                jePattern("minecraft:stripe_bottom", "white"),
                jePattern("minecraft:diagonal_left", "lime"))
                .putString("CustomName", "{\"text\":\"Banner\"}"));
        Chunk chunk = decode(provider, modernChunk(blockEntities,
                bannerSection(0, "minecraft:red_banner", Map.of("rotation", "0"))));

        assertEquals(BlockID.STANDING_BANNER, chunk.getBlockId(0, 0, 0));

        chunk.initChunk();
        BlockEntityBanner banner = onlyBanner(chunk);
        assertEquals(DyeColor.RED.getWoolData(), banner.color);
        assertEquals(DyeColor.RED.getDyeData() & 0x0f, banner.getBaseColor());
        assertEquals(2, banner.getPatternsSize());
        assertEquals(BannerPattern.Type.PATTERN_BOTTOM_STRIPE, banner.getPattern(0).getType());
        assertEquals(DyeColor.WHITE, banner.getPattern(0).getColor());
        assertEquals(BannerPattern.Type.PATTERN_LEFT_OF_DIAGONAL, banner.getPattern(1).getType());
        assertEquals(DyeColor.LIME, banner.getPattern(1).getColor());

        byte[] binary = chunk.toFastBinary();
        CompoundTag saved = read(binary);
        assertTrue(paletteContains(saved, 0, "minecraft:red_banner"));
        assertEquals("0", paletteProperties(saved, 0, "minecraft:red_banner").getString("rotation"));
        ListTag<CompoundTag> savedEntities = saved.getList("block_entities", CompoundTag.class);
        assertEquals(1, savedEntities.size());
        CompoundTag savedBanner = savedEntities.get(0);
        assertEquals("minecraft:banner", savedBanner.getString("id"));
        assertEquals("{\"text\":\"Banner\"}", savedBanner.getString("CustomName"));
        ListTag<CompoundTag> savedPatterns = savedBanner.getList("patterns", CompoundTag.class);
        assertEquals(2, savedPatterns.size());
        assertEquals("minecraft:stripe_bottom", savedPatterns.get(0).getString("pattern"));
        assertEquals("white", savedPatterns.get(0).getString("color"));
        assertEquals("minecraft:diagonal_left", savedPatterns.get(1).getString("pattern"));
        assertEquals("lime", savedPatterns.get(1).getString("color"));

        Chunk reloaded = Chunk.fromFastBinary(binary, provider);
        assertNotNull(reloaded);
        reloaded.initChunk();
        BlockEntityBanner reloadedBanner = onlyBanner(reloaded);
        assertEquals(2, reloadedBanner.getPatternsSize());
        assertEquals(BannerPattern.Type.PATTERN_LEFT_OF_DIAGONAL, reloadedBanner.getPattern(1).getType());
        assertEquals(DyeColor.LIME, reloadedBanner.getPattern(1).getColor());
        assertEquals("{\"text\":\"Banner\"}", reloadedBanner.namedTag.getString("CustomName"));
        assertEquals("{\"text\":\"Banner\"}", read(reloaded.toFastBinary())
                .getList("block_entities", CompoundTag.class).get(0).getString("CustomName"));
    }

    @Test
    void wallBannerKeepsItsColorAndFacing() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(null,
                bannerSection(0, "minecraft:blue_wall_banner", Map.of("facing", "north"))));

        assertEquals(BlockID.WALL_BANNER, chunk.getBlockId(0, 0, 0));
        chunk.initChunk();
        assertEquals(DyeColor.BLUE.getWoolData(), onlyBanner(chunk).color);

        CompoundTag saved = read(chunk.toFastBinary());
        assertTrue(paletteContains(saved, 0, "minecraft:blue_wall_banner"));
        assertEquals("north", paletteProperties(saved, 0, "minecraft:blue_wall_banner").getString("facing"));
        ListTag<CompoundTag> entities = saved.getList("block_entities", CompoundTag.class);
        assertEquals(1, entities.size());
        assertEquals("minecraft:banner", entities.get(0).getString("id"));
    }

    @Test
    void liveColorAndPatternChangesAreWrittenBack() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(null,
                bannerSection(0, "minecraft:white_banner", Map.of("rotation", "0"))));
        chunk.initChunk();
        BlockEntityBanner banner = onlyBanner(chunk);
        banner.setBaseColor(DyeColor.LIME);
        banner.color = DyeColor.LIME.getWoolData();
        banner.addPattern(new BannerPattern(BannerPattern.Type.PATTERN_PIGLIN, DyeColor.MAGENTA));

        CompoundTag saved = read(chunk.toFastBinary());
        assertTrue(paletteContains(saved, 0, "minecraft:lime_banner"));
        assertFalse(paletteContains(saved, 0, "minecraft:white_banner"));
        ListTag<CompoundTag> patterns = saved.getList("block_entities", CompoundTag.class)
                .get(0).getList("patterns", CompoundTag.class);
        assertEquals(1, patterns.size());
        assertEquals("minecraft:piglin", patterns.get(0).getString("pattern"));
        assertEquals("magenta", patterns.get(0).getString("color"));
    }

    @Test
    void uninitializedChunkKeepsTheDecodedBannerColor() throws Exception {
        LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
        Chunk chunk = decode(provider, modernChunk(null,
                bannerSection(0, "minecraft:light_blue_banner", Map.of("rotation", "0"))));
        assertFalse(chunk.isInitialized());

        CompoundTag saved = read(chunk.toFastBinary());
        assertTrue(paletteContains(saved, 0, "minecraft:light_blue_banner"));
        assertFalse(paletteContains(saved, 0, "minecraft:white_banner"));
    }

    @Test
    void everyDyeColorRoundTripsThroughTheBannerEntity() throws Exception {
        for (DyeColor color : DyeColor.values()) {
            String name = color.getName().toLowerCase(java.util.Locale.ROOT).replace(' ', '_');
            LevelProvider provider = provider(DimensionData.LEGACY_DIMENSION);
            Chunk chunk = decode(provider, modernChunk(null,
                    bannerSection(0, "minecraft:" + name + "_banner", Map.of("rotation", "0"))));
            chunk.initChunk();

            BlockEntityBanner banner = onlyBanner(chunk);
            assertEquals(color.getWoolData(), banner.color, name);
            assertEquals(color.getDyeData() & 0x0f, banner.getBaseColor(), name);
            assertTrue(paletteContains(read(chunk.toFastBinary()), 0, "minecraft:" + name + "_banner"), name);
        }
    }

    @Test
    void oneEighteenBannerPatternsUseTheOldSchema() throws Exception {
        ListTag<CompoundTag> patterns = new ListTag<>("Patterns");
        patterns.add(new CompoundTag().putString("Pattern", "cre").putInt("Color", 10));
        ListTag<CompoundTag> blockEntities = new ListTag<>("block_entities");
        blockEntities.add(new CompoundTag()
                .putString("id", "minecraft:banner")
                .putInt("x", 0)
                .putInt("y", 0)
                .putInt("z", 0)
                .putList(patterns));
        CompoundTag root = modernChunk(blockEntities,
                bannerSection(0, "minecraft:green_banner", Map.of("rotation", "0")));
        root.putInt("DataVersion", 2860); // 1.18, before the 1.20.5 banner pattern rename

        Chunk chunk = new Chunk(provider(DimensionData.LEGACY_DIMENSION), root);
        chunk.initChunk();
        BlockEntityBanner banner = onlyBanner(chunk);
        assertEquals(1, banner.getPatternsSize());
        assertEquals(BannerPattern.Type.PATTERN_CREEPER, banner.getPattern(0).getType());
        assertEquals(DyeColor.LIME, banner.getPattern(0).getColor());

        ListTag<CompoundTag> savedPatterns = read(chunk.toFastBinary())
                .getList("block_entities", CompoundTag.class)
                .get(0).getList("patterns", CompoundTag.class);
        assertEquals("minecraft:creeper", savedPatterns.get(0).getString("pattern"));
        assertEquals("lime", savedPatterns.get(0).getString("color"));
    }

    @Test
    void legacyBannerPatternsSurviveTheUpgrade() throws Exception {
        ListTag<CompoundTag> patterns = new ListTag<>("Patterns");
        patterns.add(new CompoundTag().putString("Pattern", "bs")
                .putInt("Color", DyeColor.WHITE.getDyeData() & 0x0f));
        CompoundTag level = new CompoundTag("Level")
                .putInt("xPos", 0)
                .putInt("zPos", 0)
                .putString("Status", "minecraft:full");
        ListTag<CompoundTag> sections = new ListTag<>("Sections");
        sections.add(legacyBannerSection(0, "minecraft:red_banner"));
        level.putList(sections);
        level.putList(new ListTag<CompoundTag>("TileEntities").add(
                new CompoundTag()
                        .putString("id", "minecraft:banner")
                        .putInt("x", 0)
                        .putInt("y", 0)
                        .putInt("z", 0)
                        .putList(patterns)));
        CompoundTag root = new CompoundTag().putInt("DataVersion", 2586).putCompound("Level", level);

        Chunk chunk = new Chunk(provider(DimensionData.LEGACY_DIMENSION), root);
        chunk.initChunk();
        BlockEntityBanner banner = onlyBanner(chunk);
        assertEquals(1, banner.getPatternsSize());
        assertEquals(BannerPattern.Type.PATTERN_BOTTOM_STRIPE, banner.getPattern(0).getType());
        assertEquals(DyeColor.WHITE, banner.getPattern(0).getColor());

        CompoundTag saved = read(chunk.toFastBinary());
        assertTrue(paletteContains(saved, 0, "minecraft:red_banner"));
        ListTag<CompoundTag> savedPatterns = saved.getList("block_entities", CompoundTag.class)
                .get(0).getList("patterns", CompoundTag.class);
        assertEquals(1, savedPatterns.size());
        assertEquals("minecraft:stripe_bottom", savedPatterns.get(0).getString("pattern"));
        assertEquals("white", savedPatterns.get(0).getString("color"));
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

    private static BlockEntityBanner onlyBanner(Chunk chunk) {
        Collection<BlockEntity> entities = chunk.getBlockEntities().values();
        assertEquals(1, entities.size(), "exactly one banner block entity");
        BlockEntity entity = entities.iterator().next();
        assertInstanceOf(BlockEntityBanner.class, entity);
        return (BlockEntityBanner) entity;
    }

    private static CompoundTag modernChunk(ListTag<CompoundTag> blockEntities, CompoundTag... sections) {
        ListTag<CompoundTag> list = new ListTag<>("sections");
        list.setAll(new ArrayList<>(List.of(sections)));
        CompoundTag root = new CompoundTag()
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", 0)
                .putInt("zPos", 0)
                .putString("status", "minecraft:full")
                .putList(list);
        if (blockEntities != null) {
            root.putList(blockEntities);
        }
        return root;
    }

    /** A modern section with an air + banner palette and one non-zero cell. */
    private static CompoundTag bannerSection(int sectionY, String bannerName, Map<String, String> properties) {
        JeBlockState banner = new JeBlockState(bannerName, properties);
        int[] entries = new int[CELLS];
        entries[0] = 1;
        CompoundTag section = new CompoundTag().putByte("Y", (byte) sectionY);
        section.putCompound("block_states", jeBlockStates(
                new JeBlockState[]{JeBlockState.AIR, banner}, entries));
        return section;
    }

    /** A 1.13–1.17 section holding one banner cell. */
    private static CompoundTag legacyBannerSection(int sectionY, String bannerName) {
        JeBlockState banner = new JeBlockState(bannerName, Map.of("rotation", "0"));
        CompoundTag section = new CompoundTag().putByte("Y", (byte) sectionY);
        section.putList(new ListTag<CompoundTag>("Palette").add(JeBlockState.AIR.toNbt()).add(banner.toNbt()));
        BitStorage storage = new BitStorage(BitStorage.bitsFor(2, 4), CELLS);
        storage.set(0, 1);
        section.putLongArray("BlockStates", storage.getData());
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

    private static CompoundTag jeBanner(int x, int y, int z, CompoundTag... patterns) {
        ListTag<CompoundTag> list = new ListTag<>("patterns");
        list.setAll(new ArrayList<>(List.of(patterns)));
        return new CompoundTag()
                .putString("id", "minecraft:banner")
                .putInt("x", x)
                .putInt("y", y)
                .putInt("z", z)
                .putList(list);
    }

    private static CompoundTag jePattern(String pattern, String color) {
        return new CompoundTag().putString("pattern", pattern).putString("color", color);
    }

    private static boolean paletteContains(CompoundTag root, int sectionY, String name) {
        for (CompoundTag section : root.getList("sections", CompoundTag.class).getAll()) {
            if (section.getByte("Y") == sectionY && sectionPaletteContains(section, name)) {
                return true;
            }
        }
        return false;
    }

    /** Properties of one saved palette entry; empty when the entry is missing or a bare string. */
    private static CompoundTag paletteProperties(CompoundTag root, int sectionY, String name) {
        for (CompoundTag section : root.getList("sections", CompoundTag.class).getAll()) {
            if (section.getByte("Y") != sectionY) {
                continue;
            }
            for (Tag tag : section.getCompound("block_states").getList("palette").getAll()) {
                if (tag instanceof CompoundTag compoundTag && name.equals(compoundTag.getString("id"))) {
                    CompoundTag properties = compoundTag.getCompound("properties");
                    return properties.getTags().isEmpty() ? compoundTag.getCompound("Properties") : properties;
                }
            }
        }
        return new CompoundTag();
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
