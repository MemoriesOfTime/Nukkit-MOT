package cn.nukkit.level;

import cn.nukkit.GameVersion;
import cn.nukkit.MockServer;
import cn.nukkit.block.Block;
import cn.nukkit.nbt.tag.CompoundTag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class CopperSlabPaletteTest {

    @BeforeAll
    static void initialize() {
        MockServer.init();
    }

    static Stream<Arguments> verticalHalfVersions() {
        return Stream.of(
                GameVersion.V1_20_30,
                GameVersion.V1_20_40,
                GameVersion.V1_20_50,
                GameVersion.V1_20_60,
                GameVersion.V1_20_70,
                GameVersion.V1_20_80,
                GameVersion.V1_21_0,
                GameVersion.V1_21_20,
                GameVersion.V1_21_30,
                GameVersion.V1_21_40,
                GameVersion.V1_21_50,
                GameVersion.V1_21_60,
                GameVersion.V1_21_70,
                GameVersion.V1_21_80,
                GameVersion.V1_21_90,
                GameVersion.V1_21_100,
                GameVersion.V1_21_111,
                GameVersion.V1_21_130,
                GameVersion.V1_26_0,
                GameVersion.V1_26_10,
                GameVersion.V1_26_20,
                GameVersion.V1_26_30,
                GameVersion.V1_26_40,
                GameVersion.V1_26_50,
                GameVersion.V1_26_60,
                GameVersion.V1_26_70,
                GameVersion.V1_21_2_NETEASE,
                GameVersion.V1_21_50_NETEASE,
                GameVersion.V1_21_93_NETEASE,
                GameVersion.V1_21_124_NETEASE,
                GameVersion.V1_21_130_NETEASE)
                .map(Arguments::of);
    }

    static Stream<Arguments> topSlotBitVersions() {
        return Stream.of(
                GameVersion.V1_19_20,
                GameVersion.V1_19_50,
                GameVersion.V1_19_60,
                GameVersion.V1_19_70,
                GameVersion.V1_19_80,
                GameVersion.V1_20_0,
                GameVersion.V1_20_10)
                .map(Arguments::of);
    }

    @ParameterizedTest
    @MethodSource("verticalHalfVersions")
    void legacySlabMetaMapsToTheMatchingVerticalHalf(GameVersion version) {
        BlockPalette palette = new BlockPalette(version);

        assertVerticalHalf(palette, version, Block.WAXED_OXIDIZED_CUT_COPPER_SLAB, 0, "bottom");
        assertVerticalHalf(palette, version, Block.WAXED_OXIDIZED_CUT_COPPER_SLAB, 8, "top");
        assertVerticalHalf(palette, version, Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB, 0, "bottom");
        assertVerticalHalf(palette, version, Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB, 1, "top");
        assertVerticalHalf(palette, version, Block.MUD_BRICK_DOUBLE_SLAB, 0, "bottom");
        assertVerticalHalf(palette, version, Block.MUD_BRICK_DOUBLE_SLAB, 1, "top");
    }

    @ParameterizedTest
    @MethodSource("topSlotBitVersions")
    void legacySlabMetaMapsToTheMatchingTopSlotBit(GameVersion version) {
        BlockPalette palette = new BlockPalette(version);

        assertTopSlotBit(palette, version, Block.WAXED_OXIDIZED_CUT_COPPER_SLAB, 0, 0);
        assertTopSlotBit(palette, version, Block.WAXED_OXIDIZED_CUT_COPPER_SLAB, 8, 1);
        assertTopSlotBit(palette, version, Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB, 0, 0);
        assertTopSlotBit(palette, version, Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB, 1, 1);
        if (version.getProtocol() >= GameVersion.V1_20_0.getProtocol()) {
            assertTopSlotBit(palette, version, Block.MUD_BRICK_DOUBLE_SLAB, 0, 0);
            assertTopSlotBit(palette, version, Block.MUD_BRICK_DOUBLE_SLAB, 1, 1);
        }
    }

    private static void assertVerticalHalf(BlockPalette palette, GameVersion version,
                                           int id, int meta, String expectedHalf) {
        CompoundTag state = requireLegacyState(palette, version, id, meta);
        assertEquals(expectedHalf, state.getCompound("states").getString("minecraft:vertical_half"),
                () -> version + " " + id + ":" + meta);
    }

    private static void assertTopSlotBit(BlockPalette palette, GameVersion version,
                                         int id, int meta, int expectedTop) {
        CompoundTag state = requireLegacyState(palette, version, id, meta);
        assertEquals(expectedTop, state.getCompound("states").getByte("top_slot_bit"),
                () -> version + " " + id + ":" + meta);
    }

    private static CompoundTag requireLegacyState(BlockPalette palette, GameVersion version, int id, int meta) {
        CompoundTag state = palette.getBlockStateTag(id << Block.DATA_BITS | meta);
        assertNotNull(state, () -> version + " missing legacy state " + id + ":" + meta);
        assertEquals(expectedName(id), state.getString("name"));
        return state;
    }

    private static String expectedName(int id) {
        return switch (id) {
            case Block.WAXED_OXIDIZED_CUT_COPPER_SLAB -> "minecraft:waxed_oxidized_cut_copper_slab";
            case Block.WAXED_OXIDIZED_DOUBLE_CUT_COPPER_SLAB -> "minecraft:waxed_oxidized_double_cut_copper_slab";
            case Block.MUD_BRICK_DOUBLE_SLAB -> "minecraft:mud_brick_double_slab";
            default -> throw new IllegalArgumentException("Unexpected slab id " + id);
        };
    }
}
