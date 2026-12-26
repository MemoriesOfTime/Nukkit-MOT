package cn.nukkit.level.format.modernanvil;

import cn.nukkit.block.BlockID;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockState;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.nbt.tag.Tag;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Palette entry decoding across the 26.2/26.3 field rename ({@code Name/Properties} →
 * {@code id/properties}) and the mixed palette forms used by Java Edition 26.3+.
 * <p>
 * 调色板条目解码：覆盖 26.2/26.3 的字段改名（{@code Name/Properties} → {@code id/properties}）
 * 以及 Java 版 26.3+ 的混型调色板写法。
 */
class JeBlockStateNbtTest {

    @Test
    void readsNameAndPropertiesFromPre26_3Entries() {
        CompoundTag tag = new CompoundTag()
                .putString("Name", "minecraft:oak_stairs")
                .putCompound("Properties", new CompoundTag()
                        .putString("facing", "east")
                        .putString("half", "top"));

        JeBlockState state = JeBlockState.fromNbt(tag);

        assertEquals("minecraft:oak_stairs", state.getName());
        assertEquals("east", state.getProperty("facing"));
        assertEquals("top", state.getProperty("half"));
    }

    @Test
    void readsIdAndPropertiesFrom26_3Entries() {
        CompoundTag tag = new CompoundTag()
                .putString("id", "minecraft:oak_stairs")
                .putCompound("properties", new CompoundTag()
                        .putString("facing", "west")
                        .putString("half", "bottom"));

        JeBlockState state = JeBlockState.fromNbt(tag);

        assertEquals("minecraft:oak_stairs", state.getName());
        assertEquals("west", state.getProperty("facing"));
        assertEquals("bottom", state.getProperty("half"));
    }

    @Test
    void defaultStateMayBeABareString() {
        JeBlockState state = JeBlockState.fromNbt(new StringTag("", "minecraft:stone"));
        assertEquals("minecraft:stone", state.getName());
        assertTrue(state.getProperties().isEmpty());
    }

    @Test
    void wrappedStringInAMixedPaletteListDecodesAsDefaultState() {
        // Mixed-type palette lists wrap a bare block name in a compound under the empty name.
        // 混型调色板列表会把裸方块名包进空名 compound。
        CompoundTag wrapped = new CompoundTag().putString("", "minecraft:dirt");
        JeBlockState state = JeBlockState.fromNbt(wrapped);
        assertEquals("minecraft:dirt", state.getName());
        assertTrue(state.getProperties().isEmpty());
    }

    @Test
    void sectionPaletteAcceptsBareStringsAndIdEntries() {
        ListTag<Tag> palette = new ListTag<>("palette");
        palette.add(new StringTag("", "minecraft:stone"));
        palette.add(new CompoundTag().putString("id", "minecraft:dirt"));

        BitStorage storage = new BitStorage(4, 4096);
        storage.set(5, 1);
        CompoundTag blockStates = new CompoundTag()
                .putList(palette)
                .putLongArray("data", storage.getData());
        CompoundTag sectionTag = new CompoundTag()
                .putByte("Y", (byte) 0)
                .putCompound("block_states", blockStates);

        ChunkSection section = ChunkSection.fromNbt(sectionTag, JeBlockMapper.get(), true,
                new int[ChunkSection.BIOME_CELLS]);

        assertEquals(BlockID.STONE, section.getBlockId(0, 0, 0));
        assertEquals(BlockID.STONE, section.getBlockId(15, 15, 15));
        assertEquals(BlockID.DIRT, section.getBlockId(5, 0, 0));
    }

    @Test
    void toNbtStillWritesNameAndProperties() {
        JeBlockState state = new JeBlockState("minecraft:oak_stairs", Map.of("facing", "east"));
        CompoundTag tag = state.toNbt();

        assertEquals("minecraft:oak_stairs", tag.getString("Name"));
        assertFalse(tag.containsString("id"));
        assertEquals("east", tag.getCompound("Properties").getString("facing"));
    }

    @Test
    void toNbtRenamesFieldsFor26_3() {
        JeBlockState state = new JeBlockState("minecraft:oak_stairs", Map.of("facing", "east"));
        CompoundTag tag = state.toNbt(true);

        assertEquals("minecraft:oak_stairs", tag.getString("id"));
        assertFalse(tag.containsString("Name"));
        assertEquals("east", tag.getCompound("properties").getString("facing"));
        assertFalse(tag.contains("Properties"));
    }
}
