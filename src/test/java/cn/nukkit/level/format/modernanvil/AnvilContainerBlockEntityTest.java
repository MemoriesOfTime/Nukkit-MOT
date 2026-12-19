package cn.nukkit.level.format.modernanvil;

import cn.nukkit.MockServer;
import cn.nukkit.block.BlockID;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.item.Item;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockState;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/**
 * Raw Java container block entities become live Nukkit containers with converted items, while the
 * original Java entry is kept for the Java side.
 * <p>
 * Java 容器原始方块实体转成带物品的 Nukkit 活动容器，同时保留 Java 原始条目。
 */
class AnvilContainerBlockEntityTest {

    private static final int CELLS = 4096;

    @BeforeAll
    static void initServer() {
        MockServer.init();
        BlockEntity.registerBlockEntity(BlockEntity.CHEST, BlockEntityChest.class);
    }

    @Test
    void chestItemsBecomeALiveContainerAndTheRawEntrySurvivesSaving() throws Exception {
        Chunk chunk = decode(modernChunk(chest(0, 0, 0, true),
                chestSection("minecraft:chest")));

        assertEquals(BlockID.CHEST, chunk.getBlockId(0, 0, 0));

        chunk.initChunk();
        BlockEntityChest chest = onlyChest(chunk);
        Item stack = chest.getInventory().getItem(0);
        assertNotNull(stack);
        assertNotEquals(0, stack.getId());
        assertEquals(5, stack.getCount());

        CompoundTag saved = read(chunk.toFastBinary());
        ListTag<CompoundTag> raw = saved.getList("block_entities", CompoundTag.class);
        assertEquals(1, raw.size());
        assertEquals("minecraft:chest", raw.get(0).getString("id"));
        CompoundTag javaItem = raw.get(0).getList("Items", CompoundTag.class).get(0);
        assertEquals("minecraft:stone", javaItem.getString("id"));
        assertEquals(5, javaItem.getInt("count"));

        ListTag<CompoundTag> live = saved.getCompound(Chunk.SIDECAR)
                .getList("TileEntities", CompoundTag.class);
        assertEquals(1, live.size());
        assertEquals(BlockEntity.CHEST, live.get(0).getString("id"));
        Item liveStack = NBTIO.getItemHelper(
                live.get(0).getList("Items", CompoundTag.class).get(0));
        assertNotEquals(0, liveStack.getId());
        assertEquals(5, liveStack.getCount());
    }

    @Test
    void removedChestDoesNotReturnWhenTheBlockIsReplaced() throws Exception {
        Chunk chunk = decode(modernChunk(chest(0, 0, 0, true), chestSection("minecraft:chest")));
        chunk.initChunk();
        onlyChest(chunk).close();
        chunk.setBlock(0, 0, 0, BlockID.STONE);
        CompoundTag saved = read(chunk.toFastBinary());
        assertTrue(saved.getList("block_entities").isEmpty());
        assertTrue(saved.getCompound(Chunk.SIDECAR).getList("JeBlockEntities").isEmpty());
        Chunk loaded = decode(saved);
        loaded.initChunk();
        assertTrue(loaded.getBlockEntities().isEmpty());
    }

    @Test
    void staleChestOnAnotherBlockDoesNotCreateAnInventory() {
        Chunk chunk = decode(modernChunk(chest(0, 0, 0, true), chestSection("minecraft:barrel")));
        chunk.initChunk();
        assertTrue(chunk.getBlockEntities().isEmpty());
    }

    @Test
    void lootTableOnlyChestStaysRawWithoutAnEmptyLiveChest() throws Exception {
        CompoundTag lootChest = new CompoundTag()
                .putString("id", "minecraft:chest")
                .putInt("x", 0)
                .putInt("y", 0)
                .putInt("z", 0)
                .putString("LootTable", "minecraft:chests/simple_dungeon");
        Chunk chunk = decode(modernChunk(lootChest, chestSection("minecraft:chest")));

        chunk.initChunk();

        assertTrue(chunk.getBlockEntities().isEmpty());
        ListTag<CompoundTag> raw = read(chunk.toFastBinary())
                .getList("block_entities", CompoundTag.class);
        assertEquals(1, raw.size());
        assertEquals("minecraft:chests/simple_dungeon", raw.get(0).getString("LootTable"));
    }

    private static Chunk decode(CompoundTag root) {
        LevelProvider provider = provider();
        return new Chunk(provider, root);
    }

    private static LevelProvider provider() {
        DimensionData dimension = DimensionData.LEGACY_DIMENSION;
        Level level = mock(Level.class);
        lenient().when(level.getDimensionData()).thenReturn(dimension);
        lenient().when(level.getServer()).thenReturn(MockServer.get());
        lenient().when(level.getChunkPlayers(anyInt(), anyInt())).thenReturn(Collections.emptyMap());
        LevelProvider provider = mock(LevelProvider.class);
        lenient().when(provider.getLevel()).thenReturn(level);
        lenient().when(provider.getMinBlockY()).thenReturn(dimension.getMinHeight());
        return provider;
    }

    private static BlockEntityChest onlyChest(Chunk chunk) {
        assertEquals(1, chunk.getBlockEntities().size());
        BlockEntity blockEntity = chunk.getBlockEntities().values().iterator().next();
        assertInstanceOf(BlockEntityChest.class, blockEntity);
        return (BlockEntityChest) blockEntity;
    }

    private static CompoundTag modernChunk(CompoundTag blockEntity, CompoundTag section) {
        ListTag<CompoundTag> sections = new ListTag<>("sections");
        sections.add(section);
        CompoundTag root = new CompoundTag()
                .putInt("DataVersion", Chunk.DATA_VERSION)
                .putInt("xPos", 0)
                .putInt("zPos", 0)
                .putString("status", "minecraft:full")
                .putList(sections);
        if (blockEntity != null) {
            root.putList(new ListTag<CompoundTag>("block_entities").add(blockEntity));
        }
        return root;
    }

    private static CompoundTag chestSection(String name) {
        JeBlockState chest = new JeBlockState(name, Map.of("facing", "north", "type", "single"));
        int[] entries = new int[CELLS];
        entries[0] = 1;
        CompoundTag section = new CompoundTag().putByte("Y", (byte) 0);
        ListTag<CompoundTag> palette = new ListTag<>("palette");
        for (JeBlockState state : new JeBlockState[]{JeBlockState.AIR, chest}) {
            palette.add(state.toNbt(true));
        }
        BitStorage storage = new BitStorage(BitStorage.bitsFor(2, 4), CELLS);
        storage.set(0, 1);
        section.putCompound("block_states", new CompoundTag().putList(palette)
                .putLongArray("data", storage.getData()));
        return section;
    }

    private static CompoundTag chest(int x, int y, int z, boolean withItems) {
        CompoundTag chest = new CompoundTag()
                .putString("id", "minecraft:chest")
                .putInt("x", x)
                .putInt("y", y)
                .putInt("z", z);
        if (withItems) {
            chest.putList(new ListTag<CompoundTag>("Items").add(new CompoundTag()
                    .putByte("Slot", (byte) 0)
                    .putString("id", "minecraft:stone")
                    .putInt("count", 5)));
        }
        return chest;
    }

    private static CompoundTag read(byte[] binary) throws Exception {
        return NBTIO.read(new ByteArrayInputStream(binary), ByteOrder.BIG_ENDIAN);
    }
}
