package cn.nukkit.level.format.modernanvil;

import cn.nukkit.GameVersion;
import cn.nukkit.block.Block;
import cn.nukkit.block.BlockID;
import cn.nukkit.level.biome.Biome;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.leveldb.BlockStateMapping;
import cn.nukkit.level.format.leveldb.structure.BlockStateSnapshot;
import cn.nukkit.level.format.leveldb.structure.StateBlockStorage;
import cn.nukkit.level.format.modernanvil.mapping.*;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.level.util.BitArrayVersion;
import cn.nukkit.level.util.PalettedBlockStorage;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.nbt.tag.StringTag;
import cn.nukkit.nbt.tag.Tag;
import cn.nukkit.network.protocol.ProtocolInfo;
import cn.nukkit.utils.BinaryStream;
import it.unimi.dsi.fastutil.ints.IntSet;
import lombok.extern.log4j.Log4j2;

import javax.annotation.Nullable;
import java.nio.ByteBuffer;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * An {@code anvil} sub-chunk: Bedrock block states in memory (shared with the LevelDB path), Java
 * Edition palette in the chunk NBT.
 * <p>
 * Bedrock keeps waterlogging water in a second block layer while Java Edition folds it into a
 * {@code waterlogged} property, so the codec converts in both directions. Second-layer content with
 * no Java Edition equivalent is left out of the palette and handed to the chunk sidecar by
 * {@link #collectUnmappedSecondLayer}.
 * <p>
 * 新 anvil 的子区块：内存中沿用 Bedrock 方块状态存储（与 LevelDB 路径共用 {@link StateBlockStorage}），
 * 落盘时再转换成 Java 版调色板。Bedrock 用第二层存含水方块的水，Java 版则用 {@code waterlogged}
 * 属性，编解码时双向转换；Java 版无法表达的第二层内容不进调色板，由
 * {@link #collectUnmappedSecondLayer} 交给区块侧车保存。
 */
@Log4j2
public class ChunkSection implements cn.nukkit.level.format.ChunkSection {

    /** Java 版每段的噪声群系格数。<p>Noise biome cells per Java section (4×4×4). */
    public static final int BIOME_CELLS = 64;
    /** Number of biomes in a 26.4 Java Edition section (16x16x16). */
    private static final int DENSE_BIOME_CELLS = 4096;
    private static final int BLOCK_CELLS = 4096;

    /**
     * Bedrock still-water full id, used for the second layer of waterlogged blocks. Java Edition
     * folds that water into a {@code waterlogged} property of the block itself.
     * <p>
     * Bedrock 静态水（{@code minecraft:water}，id 9）的 full id，用于可含水方块的第二层；Java 版把
     * 它折成方块的 {@code waterlogged} 属性。
     */
    private static final int WATER_FULL_ID = BlockID.STILL_WATER << Block.DATA_BITS;

    /**
     * Java Edition models a filled pot as its own {@code potted_*} block, while Bedrock keeps one
     * {@code flower_pot} whose meta 1 flag says the pot holds something.
     * <p>
     * Java 版给盆内植物单独一个 {@code potted_*} 方块；Bedrock 仍是一个 {@code flower_pot}，
     * meta 1 表示盆内有东西。
     */
    private static final int FLOWER_POT_FULL_ID = BlockID.FLOWER_POT_BLOCK << Block.DATA_BITS;
    private static final int FLOWER_POT_WITH_PLANT = FLOWER_POT_FULL_ID | 1;

    private static final Set<String> WARNED_POTTED = ConcurrentHashMap.newKeySet();

    /** The sixteen colored bed names; {@code straw_bed} is a separate block and is not colored. */
    private static final Set<String> BED_COLORS = Set.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    private final int y;
    private volatile StateBlockStorage[] storages;

    /**
     * Pot contents read from a Java palette, keyed by {@link #cellIndex(int, int, int)}: the Bedrock
     * item name, or {@link PottedPlantMapping#EMPTY} for an empty pot; {@code null} when the section
     * held no potted blocks. Decode-time only, never persisted here. {@link #copy()} deliberately
     * leaves it out: clones only serve chunk sending and never read it.
     * <p>
     * 从 Java 调色板读到的盆内植物，键为 {@link #cellIndex(int, int, int)}，值为 Bedrock 物品名，
     * 空盆记 {@link PottedPlantMapping#EMPTY}；没有花盆时为 {@code null}。仅解码期使用，不在此落盘。
     * {@link #copy()} 有意不复制它：副本只用于区块发送，不会读这份表。
     */
    private Map<Integer, String> pottedPlants;

    /**
     * Bed color read from a Java block name, keyed by {@link #cellIndex(int, int, int)}; decode-time
     * only. Like {@link #pottedPlants}, {@link #copy()} leaves it out because clones only serve
     * chunk sending.
     * <p>
     * 从 Java 方块名读到的床颜色，键为 {@link #cellIndex(int, int, int)}；仅解码期使用。与
     * {@link #pottedPlants} 一样，{@link #copy()} 不复制它，因为副本只用于区块发送。
     */
    private Map<Integer, String> bedColors;

    /**
     * Banner color read from a Java block name, keyed by {@link #cellIndex(int, int, int)};
     * decode-time only. Like {@link #pottedPlants}, {@link #copy()} leaves it out because clones
     * only serve chunk sending.
     * <p>
     * 从 Java 方块名读到的旗帜颜色，键为 {@link #cellIndex(int, int, int)}；仅解码期使用。与
     * {@link #pottedPlants} 一样，{@link #copy()} 不复制它，因为副本只用于区块发送。
     */
    private Map<Integer, String> bannerColors;

    private CompoundTag denseBiomes;
    private CompoundTag noiseBiomes;
    private PalettedBlockStorage biomeStorage;
    private BitSet biomeEdits;

    protected byte[] blockLight;
    protected byte[] skyLight;
    protected boolean hasBlockLight;
    protected boolean hasSkyLight;

    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Lock readLock = this.lock.readLock();
    private final Lock writeLock = this.lock.writeLock();
    private final ReentrantLock skyLightLock = new ReentrantLock();

    public ChunkSection(int y, boolean hasSkyLight) {
        this.y = y;
        this.hasSkyLight = hasSkyLight;
        this.storages = new StateBlockStorage[]{new StateBlockStorage(), new StateBlockStorage()};
    }

    private ChunkSection(int y, StateBlockStorage[] storages, byte[] blockLight, byte[] skyLight,
                         boolean hasBlockLight, boolean hasSkyLight) {
        this.y = y;
        this.storages = storages;
        this.blockLight = blockLight;
        this.skyLight = skyLight;
        this.hasBlockLight = hasBlockLight;
        this.hasSkyLight = hasSkyLight;
    }

    /**
     * Pot contents read from a Java palette; empty when the section held no potted blocks.
     * <p>
     * 从 Java 调色板读到的盆内植物；没有花盆时为空表。
     */
    Map<Integer, String> getPottedPlants() {
        Map<Integer, String> plants = this.pottedPlants;
        return plants == null ? Collections.emptyMap() : plants;
    }

    /**
     * Bed colors read from Java block names; empty when the section held no colored beds.
     * <p>
     * 从 Java 方块名读到的床颜色；没有彩色床时为空表。
     */
    Map<Integer, String> getBedColors() {
        Map<Integer, String> colors = this.bedColors;
        return colors == null ? Collections.emptyMap() : colors;
    }

    /**
     * Banner colors read from Java block names; empty when the section held no colored banners.
     * <p>
     * 从 Java 方块名读到的旗帜颜色；没有彩色旗帜时为空表。
     */
    Map<Integer, String> getBannerColors() {
        Map<Integer, String> colors = this.bannerColors;
        return colors == null ? Collections.emptyMap() : colors;
    }

    /**
     * Packed cell index, the layout {@link StateBlockStorage} and {@code writeBlockStates} use.
     * <p>
     * 打包后的格子索引，与 {@link StateBlockStorage} 和 {@code writeBlockStates} 的布局一致。
     */
    static int cellIndex(int x, int y, int z) {
        return (x << 8) | (z << 4) | y;
    }

    // ------------------------------------------------------------------
    // disk codec
    // ------------------------------------------------------------------

    /**
     * Serializes one {@code sections[]} entry.
     *
     * @param biomes 64 biome ids for this section, indexed {@code (y << 4) | (z << 2) | x}
     */
    public CompoundTag toNbt(JeBlockMapper mapper, int[] biomes) {
        return this.toNbt(mapper, biomes, BlockNeighborhood.NONE, Chunk.DATA_VERSION);
    }

    /**
     * Serializes one {@code sections[]} entry, resolving the Java Edition shapes that depend on the
     * neighbours (stair {@code shape}, fence and pane connections).
     *
     * @param neighborhood neighbour view; {@link BlockNeighborhood#NONE} keeps stored shapes
     */
    public CompoundTag toNbt(JeBlockMapper mapper, int[] biomes, BlockNeighborhood neighborhood) {
        return this.toNbt(mapper, biomes, neighborhood, Chunk.DATA_VERSION);
    }

    /**
     * Serializes one section for a specific target data version.
     * 26.3 renamed the palette fields, 26.4 moved the dense biomes into {@code biomes}.
     */
    public CompoundTag toNbt(JeBlockMapper mapper, int[] biomes, BlockNeighborhood neighborhood, int dataVersion) {
        return this.toNbt(mapper, biomes, neighborhood, dataVersion, Collections.emptyMap());
    }

    /**
     * Serializes one section, letting the chunk override cells whose Java form is a
     * {@code potted_*} block (Bedrock keeps only a flower pot there).
     * <p>
     * 序列化时允许区块覆盖那些 Java 形态是 {@code potted_*} 的格子（Bedrock 侧只有一个花盆方块）。
     *
     * @param pottedPlants Java potted state by {@link #cellIndex(int, int, int)}
     */
    CompoundTag toNbt(JeBlockMapper mapper, int[] biomes, BlockNeighborhood neighborhood, int dataVersion,
                      Map<Integer, JeBlockState> pottedPlants) {
        CompoundTag states = this.writeBlockStates(mapper, neighborhood, dataVersion >= 5023, pottedPlants);
        CompoundTag tag = this.sectionTag(states);
        if (dataVersion >= 5128) { // 26.4
            tag.putCompound("noise_biomes", writeBiomes(biomes));
            tag.putCompound("biomes", writeDenseBiomes(biomes));
        } else {
            tag.putCompound("biomes", writeBiomes(biomes));
        }

        return tag;
    }

    CompoundTag writeChunkSection(Map<Integer, JeBlockState> overrides) {
        // Placement and block updates already maintain shape bits, including explicit zeroes.
        CompoundTag states = this.writeBlockStates(JeBlockMapper.get(), BlockNeighborhood.NONE,
                Chunk.DATA_VERSION >= 5023, overrides);
        return this.sectionTag(states);
    }

    private CompoundTag sectionTag(CompoundTag states) {
        CompoundTag tag = new CompoundTag().putByte("Y", this.y).putCompound("block_states", states);
        this.skyLightLock.lock();
        try {
            if (this.blockLight != null) {
                tag.putByteArray("BlockLight", this.blockLight.clone());
                this.hasBlockLight = true;
            }
            if (this.skyLight != null) {
                tag.putByteArray("SkyLight", this.skyLight.clone());
                this.hasSkyLight = true;
            }
        } finally {
            this.skyLightLock.unlock();
        }
        return tag;
    }

    // Java omits all-zero layers. Empty space inherits the bottom row of the next lit section.
    void restoreSkyLight(byte[] above) {
        if (this.skyLight != null) {
            return;
        }
        if (!this.isEmpty()) {
            this.skyLight = new byte[2048];
        } else if (above != null) {
            this.skyLight = new byte[2048];
            for (int row = 0; row < 2048; row += 128) {
                System.arraycopy(above, 0, this.skyLight, row, 128);
            }
        }
    }

    private static int fullIdForJava(StateBlockStorage blocks, int index) {
        if (blocks == null) return 0;
        int fullId = blocks.get(index);
        if (fullId == (BlockID.CHORUS_PLANT << Block.DATA_BITS)) {
            return fullId | blocks.getBlockState(index).getChorusConnections();
        }
        return fullId;
    }

    private CompoundTag writeBlockStates(JeBlockMapper mapper, BlockNeighborhood neighborhood,
                                         boolean renamedFields, Map<Integer, JeBlockState> pottedPlants) {
        this.readLock.lock();
        try {
            StateBlockStorage blocks = this.storages.length > 0 ? this.storages[0] : null;
            // The second layer only ever holds waterlogging water in Bedrock; skip it when empty.
            StateBlockStorage second = this.storages.length > 1 && !this.storages[1].isEmpty()
                    ? this.storages[1] : null;
            Map<JeBlockState, Integer> paletteIndex = new LinkedHashMap<>();
            int[] indices = new int[BLOCK_CELLS];
            int sidecarWater = 0;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int index = (x << 8) | (z << 4) | y;
                        JeBlockState overridden = pottedPlants.get(index);
                        if (overridden != null) {
                            // The live block is a flower pot; only this map knows which plant it holds.
                            Integer paletteSlot = paletteIndex.get(overridden);
                            if (paletteSlot == null) {
                                paletteSlot = paletteIndex.size();
                                paletteIndex.put(overridden, paletteSlot);
                            }
                            indices[(y << 8) | (z << 4) | x] = paletteSlot;
                            continue;
                        }
                        int fullId = fullIdForJava(blocks, index);
                        int secondId = second == null ? 0 : second.get(index);
                        JeBlockState state;
                        if (fullId == 0 && isWater(secondId)) {
                            // Only water is left in the second layer (the block above it is gone):
                            // Java Edition stores that as plain water in the cell itself.
                            state = mapper.toJava(secondId);
                        } else {
                            state = mapper.toJava(fullId);
                            if (fullId != 0 && isWater(secondId)) {
                                // Java Edition has no separate water layer: fold the water into the
                                // block's own waterlogged property when that block supports it.
                                JeBlockState waterlogged = JePropertyMapping.withWaterlogged(state);
                                if (waterlogged == state) {
                                    // Not expressible as a property: the chunk keeps this cell in
                                    // its sidecar, see collectUnmappedSecondLayer.
                                    sidecarWater++;
                                }
                                state = waterlogged;
                            }
                        }
                        if (neighborhood != BlockNeighborhood.NONE && JeShapeMapping.needsNeighbors(state)) {
                            state = JeShapeMapping.apply(state, x, (this.y << 4) + y, z,
                                    mapper, neighborhood);
                        }
                        Integer paletteSlot = paletteIndex.get(state);
                        if (paletteSlot == null) {
                            paletteSlot = paletteIndex.size();
                            paletteIndex.put(state, paletteSlot);
                        }
                        indices[(y << 8) | (z << 4) | x] = paletteSlot;
                    }
                }
            }
            if (sidecarWater > 0) {
                log.debug("Section y={}: {} second-layer water cells have no waterlogged state and stay in"
                        + " the chunk sidecar", this.y, sidecarWater);
            }
            return packPalette(paletteIndex.keySet().toArray(new JeBlockState[0]), indices, 4, renamedFields);
        } finally {
            this.readLock.unlock();
        }
    }

    /** Whether a Bedrock full id is still or flowing water. */
    private static boolean isWater(int fullId) {
        int id = fullId >> Block.DATA_BITS;
        return id == BlockID.WATER || id == BlockID.STILL_WATER;
    }

    /**
     * Whether a second-layer cell survives the palette: water under a waterloggable block becomes
     * the block's {@code waterlogged} property, water over air becomes a water block, and
     * everything else has no Java Edition equivalent.
     */
    private static boolean isRepresentable(int baseId, int secondId, JeBlockMapper mapper) {
        if (secondId == 0) {
            return true;
        }
        if (!isWater(secondId)) {
            return false;
        }
        return baseId == 0 || JePropertyMapping.isWaterloggable(mapper.toJava(baseId).getName());
    }

    // A Java substitute (e.g. barrier for a border block) can be as lossy as air.
    int[] collectUnmappedFirstLayer(JeBlockMapper mapper) {
        this.readLock.lock();
        try {
            StateBlockStorage blocks = this.storages[0];
            if (blocks.isEmpty()) {
                return EMPTY_LAYER;
            }
            var cells = new it.unimi.dsi.fastutil.ints.IntArrayList();
            int previous = 0;
            boolean preserve = false;
            for (int index = 0; index < BLOCK_CELLS; index++) {
                int fullId = blocks.get(index);
                if (fullId != previous) {
                    preserve = fullId != 0 && mapper.toFullId(mapper.toJava(fullId)) != fullId;
                    previous = fullId;
                }
                if (preserve) {
                    cells.add(index);
                    cells.add(fullId);
                }
            }
            return cells.toIntArray();
        } finally {
            this.readLock.unlock();
        }
    }

    /**
     * Second-layer cells that Java Edition cannot hold, as {@code index, fullId} pairs. The chunk
     * parks them in its sidecar so a Nukkit round trip does not silently drop them.
     * <p>
     * Java 版无法表达的第二层方块，返回 {@code 索引, fullId} 成对数组；区块会把它存进侧车，
     * 避免 Nukkit 往返时静默丢失。
     */
    public int[] collectUnmappedSecondLayer(JeBlockMapper mapper) {
        this.readLock.lock();
        try {
            StateBlockStorage second = this.storages.length > 1 ? this.storages[1] : null;
            if (second == null || second.isEmpty()) {
                return EMPTY_LAYER;
            }
            StateBlockStorage blocks = this.storages.length > 0 ? this.storages[0] : null;
            it.unimi.dsi.fastutil.ints.IntArrayList cells = new it.unimi.dsi.fastutil.ints.IntArrayList();
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int index = (x << 8) | (z << 4) | y;
                        int secondId = second.get(index);
                        if (secondId == 0) {
                            continue;
                        }
                        int baseId = blocks == null ? 0 : blocks.get(index);
                        if (!isRepresentable(baseId, secondId, mapper)) {
                            cells.add(index);
                            cells.add(secondId);
                        }
                    }
                }
            }
            return cells.toIntArray();
        } finally {
            this.readLock.unlock();
        }
    }

    private static final int[] EMPTY_LAYER = new int[0];

    /** Restores one sidecar second-layer cell; {@code index} is {@code (x << 8) | (z << 4) | y}. */
    public void restoreSecondLayer(int index, int fullId) {
        if (fullId == 0 || index < 0 || index >= BLOCK_CELLS) {
            return;
        }
        this.writeLock.lock();
        try {
            if (this.storages.length < 2) {
                this.createLayer(1);
            }
            int x = (index >> 8) & 0x0f;
            int z = (index >> 4) & 0x0f;
            int y = index & 0x0f;
            this.storages[1].set(x, y, z, fullId);
        } finally {
            this.writeLock.unlock();
        }
    }

    private static CompoundTag packPalette(JeBlockState[] palette, int[] indices, int minBits,
                                           boolean renamedFields) {
        CompoundTag tag = new CompoundTag();
        tag.putList(JeBlockState.writePalette(palette, renamedFields));
        if (palette.length > 1) {
            int bits = BitStorage.bitsFor(palette.length, minBits);
            BitStorage storage = new BitStorage(bits, indices.length);
            for (int i = 0; i < indices.length; i++) {
                storage.set(i, indices[i]);
            }
            tag.putLongArray("data", storage.getData());
        }
        return tag;
    }

    private static CompoundTag writeBiomes(int[] biomes) {
        String[] names = new String[BIOME_CELLS];
        for (int i = 0; i < BIOME_CELLS; i++) {
            names[i] = biomeName(biomes, i);
        }
        return packBiomePalette(names, BIOME_CELLS);
    }

    private static CompoundTag writeDenseBiomes(int[] biomes) {
        String[] cells = new String[BIOME_CELLS];
        for (int i = 0; i < cells.length; i++) {
            cells[i] = biomeName(biomes, i);
        }
        return expandBiomes(cells);
    }

    private static CompoundTag expandBiomes(String[] cells) {
        String[] names = new String[DENSE_BIOME_CELLS];
        for (int i = 0; i < names.length; i++) {
            names[i] = cells[noiseCell(i)];
        }
        return packBiomePalette(names, names.length);
    }

    private static int noiseCell(int index) {
        int x = (index & 15) >> 2;
        int z = ((index >> 4) & 15) >> 2;
        int y = index >> 10;
        return (y << 4) | (z << 2) | x;
    }

    private static String biomeName(int[] biomes, int cell) {
        int id = (biomes != null && cell < biomes.length) ? biomes[cell] : 1;
        return biomeName(id);
    }

    private static String biomeName(int id) {
        String bedrockName = Biome.getBiomeNameFromId(ProtocolInfo.CURRENT_PROTOCOL, id);
        // Bedrock ids without a name, and Bedrock-only biomes, fall back to plains.
        String javaName = bedrockName == null ? null : JeBiomeMapping.toJava(bedrockName);
        return "minecraft:" + (javaName == null ? "plains" : javaName);
    }

    private static CompoundTag packBiomePalette(String[] names, int cells) {
        Map<String, Integer> paletteIndex = new LinkedHashMap<>();
        int[] indices = new int[cells];
        for (int i = 0; i < cells; i++) {
            Integer index = paletteIndex.get(names[i]);
            if (index == null) {
                index = paletteIndex.size();
                paletteIndex.put(names[i], index);
            }
            indices[i] = index;
        }

        CompoundTag tag = new CompoundTag();
        ListTag<StringTag> palette = new ListTag<>("palette");
        for (String name : paletteIndex.keySet()) {
            palette.add(new StringTag("", name));
        }
        tag.putList(palette);
        if (palette.size() > 1) {
            int bits = BitStorage.bitsFor(palette.size(), 1);
            BitStorage storage = new BitStorage(bits, cells);
            for (int i = 0; i < cells; i++) {
                storage.set(i, indices[i]);
            }
            tag.putLongArray("data", storage.getData());
        }
        return tag;
    }

    /**
     * Reads one {@code sections[]} entry. {@code biomesOut} receives the 64 section biome ids.
     */
    public static ChunkSection fromNbt(CompoundTag tag, JeBlockMapper mapper, boolean hasSkyLight, int[] biomesOut) {
        return fromNbt(tag, mapper, hasSkyLight, biomesOut, Chunk.DATA_VERSION);
    }

    /** Reads one section, applying the Java 1.13-only name fixes implied by {@code dataVersion}. */
    public static ChunkSection fromNbt(CompoundTag tag, JeBlockMapper mapper, boolean hasSkyLight,
                                       int[] biomesOut, int dataVersion) {
        int y = tag.getByte("Y");
        StateBlockStorage blocks = new StateBlockStorage();
        StateBlockStorage water = new StateBlockStorage();
        Map<Integer, String> pottedPlants = null;
        Map<Integer, String> bedColors = null;
        Map<Integer, String> bannerColors = null;
        CompoundTag blockStates = tag.getCompound("block_states");
        if (!blockStates.getTags().isEmpty()) {
            JeBlockState[] palette = readBlockPalette(blockStates);
            if (palette.length > 0) {
                PaletteEntry[] entries = resolvePalette(palette, mapper, dataVersion);
                String[] paletteBanners = bannerColors(palette);
                int bits = BitStorage.bitsFor(palette.length, 4);
                long[] data = blockStates.getLongArray("data");
                BitStorage storage = data.length == BitStorage.length(bits, BLOCK_CELLS)
                        ? new BitStorage(bits, BLOCK_CELLS, data) : null;
                for (int y0 = 0; y0 < 16; y0++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            int jeIndex = (y0 << 8) | (z << 4) | x;
                            int paletteEntry = storage == null ? 0 : storage.get(jeIndex);
                            if (paletteEntry < 0 || paletteEntry >= entries.length) {
                                paletteEntry = 0;
                            }
                            PaletteEntry entry = entries[paletteEntry];
                            place(blocks, water, x, y0, z, entry);
                            int cell = cellIndex(x, y0, z);
                            if (entry.pottedItem != null) {
                                pottedPlants = putCell(pottedPlants, cell, entry.pottedItem);
                            }
                            if (entry.bedColor != null) {
                                bedColors = putCell(bedColors, cell, entry.bedColor);
                            }
                            if (paletteBanners != null && paletteBanners[paletteEntry] != null) {
                                bannerColors = putCell(bannerColors, cell, paletteBanners[paletteEntry]);
                            }
                        }
                    }
                }
            }
        }

        byte[] blockLight = tag.getByteArray("BlockLight");
        byte[] skyLight = tag.getByteArray("SkyLight");
        ChunkSection section = new ChunkSection(y,
                new StateBlockStorage[]{blocks, water},
                blockLight.length == 2048 ? blockLight : null,
                skyLight.length == 2048 ? skyLight : null,
                blockLight.length == 2048,
                hasSkyLight);
        section.readBiomes(tag, biomesOut);
        section.pottedPlants = pottedPlants;
        section.bedColors = bedColors;
        section.bannerColors = bannerColors;
        return section;
    }

    /**
     * Reads a 1.13–1.17 section: {@code Palette} + {@code BlockStates} (spanning up to 1.15,
     * no-spanning from 1.16). The long-array length decides which packing was used.
     * <p>
     * 读取 1.13–1.17 的 section：{@code Palette} + {@code BlockStates}（1.15 及以前跨 long，
     * 1.16 起不跨），用 long 数组长度自动判断打包方式。
     */
    public static ChunkSection fromLegacyNbt(CompoundTag tag, JeBlockMapper mapper, boolean hasSkyLight, int[] biomesOut) {
        return fromLegacyNbt(tag, mapper, hasSkyLight, biomesOut, Chunk.DATA_VERSION);
    }

    /** Reads a 1.13–1.17 section, applying the Java 1.13-only name fixes implied by {@code dataVersion}. */
    public static ChunkSection fromLegacyNbt(CompoundTag tag, JeBlockMapper mapper, boolean hasSkyLight,
                                             int[] biomesOut, int dataVersion) {
        int y = tag.getByte("Y");
        StateBlockStorage blocks = new StateBlockStorage();
        StateBlockStorage water = new StateBlockStorage();
        Map<Integer, String> pottedPlants = null;
        Map<Integer, String> bedColors = null;
        Map<Integer, String> bannerColors = null;

        ListTag<CompoundTag> paletteTag = tag.getList("Palette", CompoundTag.class);
        if (paletteTag == null || paletteTag.size() == 0) {
            paletteTag = tag.getList("palette", CompoundTag.class);
        }
        long[] data = tag.getLongArray("BlockStates");
        if (data.length == 0) {
            data = tag.getLongArray("data");
        }

        if (paletteTag != null && paletteTag.size() > 0) {
            JeBlockState[] palette = new JeBlockState[paletteTag.size()];
            for (int i = 0; i < palette.length; i++) {
                palette[i] = JeBlockState.fromNbt(paletteTag.get(i));
            }
            PaletteEntry[] entries = resolvePalette(palette, mapper, dataVersion);
            String[] paletteBanners = bannerColors(palette);

            if (palette.length == 1 || data.length == 0) {
                PaletteEntry single = entries[0];
                if (single.fullId != 0) {
                    for (int y0 = 0; y0 < 16; y0++) {
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x++) {
                                place(blocks, water, x, y0, z, single);
                                int cell = cellIndex(x, y0, z);
                                if (single.pottedItem != null) {
                                    pottedPlants = putCell(pottedPlants, cell, single.pottedItem);
                                }
                                if (single.bedColor != null) {
                                    bedColors = putCell(bedColors, cell, single.bedColor);
                                }
                                if (paletteBanners != null && paletteBanners[0] != null) {
                                    bannerColors = putCell(bannerColors, cell, paletteBanners[0]);
                                }
                            }
                        }
                    }
                }
            } else {
                int paletteBits = BitStorage.bitsFor(palette.length, 4);
                int bits = BitStorage.legacyBits(paletteBits, data.length);
                boolean spanned = BitStorage.isSpanned(bits, data.length);
                BitStorage storage = spanned ? null
                        : (data.length == BitStorage.length(bits, BLOCK_CELLS)
                        ? new BitStorage(bits, BLOCK_CELLS, data) : null);
                for (int y0 = 0; y0 < 16; y0++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            int jeIndex = (y0 << 8) | (z << 4) | x;
                            int entry = spanned
                                    ? BitStorage.unpackSpanned(data, bits, jeIndex)
                                    : (storage == null ? 0 : storage.get(jeIndex));
                            if (entry < 0 || entry >= entries.length) {
                                entry = 0;
                            }
                            PaletteEntry resolved = entries[entry];
                            place(blocks, water, x, y0, z, resolved);
                            int cell = cellIndex(x, y0, z);
                            if (resolved.pottedItem != null) {
                                pottedPlants = putCell(pottedPlants, cell, resolved.pottedItem);
                            }
                            if (resolved.bedColor != null) {
                                bedColors = putCell(bedColors, cell, resolved.bedColor);
                            }
                            if (paletteBanners != null && paletteBanners[entry] != null) {
                                bannerColors = putCell(bannerColors, cell, paletteBanners[entry]);
                            }
                        }
                    }
                }
            }
        }

        byte[] blockLight = tag.getByteArray("BlockLight");
        byte[] skyLight = tag.getByteArray("SkyLight");
        ChunkSection section = new ChunkSection(y,
                new StateBlockStorage[]{blocks, water},
                blockLight.length == 2048 ? blockLight : null,
                skyLight.length == 2048 ? skyLight : null,
                blockLight.length == 2048,
                hasSkyLight);
        section.pottedPlants = pottedPlants;
        section.bedColors = bedColors;
        section.bannerColors = bannerColors;
        return section;
    }

    /** A palette entry resolved to Bedrock: base block plus the waterlogging flag. */
    private static final class PaletteEntry {
        final int fullId;
        final boolean waterlogged;
        /** Bedrock item inside the pot, {@link PottedPlantMapping#EMPTY} for an empty pot, else null. */
        final String pottedItem;
        /** Dye color of a colored bed block, else null. */
        final String bedColor;

        PaletteEntry(int fullId, boolean waterlogged, String pottedItem) {
            this(fullId, waterlogged, pottedItem, null);
        }

        PaletteEntry(int fullId, boolean waterlogged, String pottedItem, String bedColor) {
            this.fullId = fullId;
            this.waterlogged = waterlogged;
            this.pottedItem = pottedItem;
            this.bedColor = bedColor;
        }
    }

    /** Dye color id of a colored bed block, or null for other blocks (including straw beds). */
    private static String bedColor(String javaName) {
        if (!javaName.startsWith("minecraft:") || !javaName.endsWith("_bed")) {
            return null;
        }
        String color = javaName.substring("minecraft:".length(), javaName.length() - "_bed".length());
        return BED_COLORS.contains(color) ? color : null;
    }

    /** Dye color per palette entry for Java banners, or null when the section has none. */
    private static String[] bannerColors(JeBlockState[] palette) {
        String[] colors = null;
        for (int i = 0; i < palette.length; i++) {
            String color = BannerMapping.colorOf(palette[i].getName());
            if (color != null) {
                if (colors == null) {
                    colors = new String[palette.length];
                }
                colors[i] = color;
            }
        }
        return colors;
    }

    /** Adds one decode-time cell value, creating the map on first use. */
    private static Map<Integer, String> putCell(Map<Integer, String> cells, int cell, String value) {
        Map<Integer, String> target = cells == null ? new HashMap<>() : cells;
        target.put(cell, value);
        return target;
    }

    /**
     * Renames blocks whose meaning changed before {@code dataVersion}. 1.13's {@code stone_slab} was
     * the smooth stone slab; the 1.14 datafixer renames it, and a modern chunk keeps the name.
     * <p>
     * 按数据版本重命名语义发生过变化的方块。1.13 的 {@code stone_slab} 是平滑石台阶，1.14 datafixer
     * 会改名；现代区块保留原名。
     */
    private static JeBlockState[] normalizeLegacyNames(JeBlockState[] palette, int dataVersion) {
        if (dataVersion <= 0 || dataVersion >= Chunk.SMOOTH_STONE_SLAB_RENAME_VERSION) {
            return palette;
        }
        JeBlockState[] normalized = null;
        for (int i = 0; i < palette.length; i++) {
            if (!"minecraft:stone_slab".equals(palette[i].getName())) {
                continue;
            }
            if (normalized == null) {
                normalized = palette.clone();
            }
            normalized[i] = new JeBlockState("minecraft:smooth_stone_slab", palette[i].getProperties());
        }
        return normalized == null ? palette : normalized;
    }

    /**
     * Resolves Java palette entries to Bedrock full ids, splitting off the {@code waterlogged}
     * property: Bedrock keeps that water in the section's second block layer.
     */
    private static PaletteEntry[] resolvePalette(JeBlockState[] palette, JeBlockMapper mapper, int dataVersion) {
        palette = normalizeLegacyNames(palette, dataVersion);
        PaletteEntry[] resolved = new PaletteEntry[palette.length];
        for (int i = 0; i < palette.length; i++) {
            JeBlockState state = palette[i];
            if (state.getProperties().isEmpty()) {
                // 26.3+ default palettes omit properties; the waterlogged default still has to
                // create the Bedrock second layer.
                Map<String, String> defaults = JePropertyMapping.defaultProperties(state.getName());
                if (!defaults.isEmpty()) {
                    Map<String, String> merged = new LinkedHashMap<>(defaults);
                    state = new JeBlockState(state.getName(), merged);
                }
            }
            String name = state.getName();
            if (PottedPlantMapping.isPotted(name)) {
                // Java's potted_* carries the plant in the block name; Bedrock has one flower pot
                // and keeps the plant in its block entity.
                String item = PottedPlantMapping.toBedrockItem(name);
                if (item == null) {
                    if (WARNED_POTTED.add(name)) {
                        log.warn("[anvil] no Bedrock item for {}, writing an empty pot", name);
                    }
                    resolved[i] = new PaletteEntry(FLOWER_POT_FULL_ID, false, PottedPlantMapping.EMPTY);
                } else {
                    resolved[i] = new PaletteEntry(FLOWER_POT_WITH_PLANT, false, item);
                }
                continue;
            }
            if ("minecraft:flower_pot".equals(name)) {
                resolved[i] = new PaletteEntry(FLOWER_POT_FULL_ID, JePropertyMapping.isWaterlogged(state),
                        PottedPlantMapping.EMPTY);
                continue;
            }
            boolean waterlogged = JePropertyMapping.isWaterlogged(state);
            int fullId = mapper.toFullId(waterlogged
                    ? state.without(JePropertyMapping.WATERLOGGED) : state);
            resolved[i] = new PaletteEntry(fullId, waterlogged && fullId != 0, null, bedColor(name));
        }
        return resolved;
    }

    private static void place(StateBlockStorage blocks, StateBlockStorage water,
                              int x, int y, int z, PaletteEntry entry) {
        if (entry.fullId == 0) {
            return;
        }
        blocks.set(x, y, z, entry.fullId);
        if (entry.waterlogged) {
            water.set(x, y, z, WATER_FULL_ID);
        }
    }

    private static JeBlockState[] readBlockPalette(CompoundTag blockStates) {
        // 26.3+ may store a default state as a bare string, so the list entries are not always compounds.
        ListTag<? extends Tag> paletteTag = blockStates.getList("palette");
        if (paletteTag == null || paletteTag.size() == 0) {
            return new JeBlockState[0];
        }
        JeBlockState[] palette = new JeBlockState[paletteTag.size()];
        for (int i = 0; i < palette.length; i++) {
            palette[i] = JeBlockState.fromNbt(paletteTag.get(i));
        }
        return palette;
    }

    /**
     * Reads the section biomes. Java Edition 26.4 stores 4096 (16³) cells under {@code biomes},
     * older chunks and the {@code noise_biomes} fallback use 64 (4³) cells; the long array length
     * tells the two layouts apart.
     * <p>
     * 读取子区块群系：26.4 的 {@code biomes} 是 16³（4096 格），旧区块与 {@code noise_biomes} 回退
     * 是 4³（64 格），用 long 数组长度区分两种布局。
     */
    private void readBiomes(CompoundTag sectionTag, int[] out) {
        if (out == null || out.length < BIOME_CELLS) {
            return;
        }
        Arrays.fill(out, 1);
        CompoundTag biomes = sectionTag.getCompound("biomes");
        CompoundTag noise = sectionTag.getCompound("noise_biomes");
        int size = biomeSize(biomes);
        if (biomeSize(noise) == BIOME_CELLS) {
            this.noiseBiomes = noise;
        }
        if (size == 0) {
            if (this.noiseBiomes != null) {
                readBiomeContainer(noise, out);
            }
            return;
        }
        readBiomeContainer(biomes, out);
        if (size == BIOME_CELLS && (this.noiseBiomes == null || biomes.getList("palette").size() > 1)) {
            this.noiseBiomes = biomes.copy();
            return;
        }
        this.denseBiomes = biomes;
        if (this.noiseBiomes == null) {
            this.noiseBiomes = writeBiomes(out);
        }
    }

    private static int biomeSize(CompoundTag container) {
        int count = container.getList("palette").size();
        if (count == 0) {
            return 0;
        }
        int bits = BitStorage.bitsFor(count, 1);
        int length = container.getLongArray("data").length;
        if (count == 1 || length == BitStorage.length(bits, BIOME_CELLS)) {
            return BIOME_CELLS;
        }
        return length == BitStorage.length(bits, DENSE_BIOME_CELLS) ? DENSE_BIOME_CELLS : 0;
    }

    void setLegacyBiomes(int[] cells) {
        this.noiseBiomes = writeBiomes(cells);
    }

    // 旧 MOT 只把每个 4×4 区域的中心写入 Java 调色板。两份调色板都吻合时才采用精确列。
    // Old MOT sampled 4×4 centres. Only replace matching projections, preserving imported Java caves.
    void restoreLegacyBiomeColumns(byte[] columns) {
        if (this.noiseBiomes == null || this.denseBiomes == null) return;
        String[] noise = unpackBiomeNames(this.noiseBiomes, BIOME_CELLS);
        for (int i = 0; i < noise.length; i++) {
            int id = columns[biomeColumn(centerCellIndex(i))] & 255;
            // 旧版缺少这些 ID 的 Java 名，写出时统一替换成平原。
            // Older writers substituted plains for these missing Java names.
            if (id >= 192 && id <= 196 && noise[i].equals("minecraft:plains")) continue;
            if (!noise[i].equals(biomeName(id))) return;
        }
        String[] dense = unpackBiomeNames(this.denseBiomes, DENSE_BIOME_CELLS);
        for (int i = 0; i < dense.length; i++) {
            if (!dense[i].equals(noise[noiseCell(i)])) return;
        }
        this.noiseBiomes = null;
        this.denseBiomes = null;
        this.biomeStorage = null;
    }

    boolean hasBiomeData() {
        return this.biomeStorage != null || this.noiseBiomes != null;
    }

    PalettedBlockStorage biomeStorage(byte[] columns) {
        if (this.biomeStorage == null) {
            CompoundTag source = this.denseBiomes != null ? this.denseBiomes : this.noiseBiomes;
            this.biomeStorage = source == null ? PalettedBlockStorage.fromBiomeColumns(columns) : decodeBiomes(source);
        }
        return this.biomeStorage;
    }

    private static PalettedBlockStorage decodeBiomes(CompoundTag source) {
        int size = biomeSize(source);
        int[] ids = new int[size];
        readBiomeContainer(source, ids);
        PalettedBlockStorage palette = PalettedBlockStorage.createWithDefaultState(BitArrayVersion.V0, ids[0]);
        for (int i = 0; i < DENSE_BIOME_CELLS; i++) {
            int cell = size == BIOME_CELLS ? noiseCell(i) : i;
            if (ids[cell] != ids[0]) {
                palette.setBlock(storageIndex(i), ids[cell]);
            }
        }
        return palette;
    }

    // Java 的 X 最快变化，基岩版则为 Y。/ Java uses X as the fast axis, Bedrock uses Y.
    private static int storageIndex(int index) {
        return ((index & 15) << 8) | (index & 240) | (index >> 8);
    }

    void setBiomeCell(int index, int id, byte[] columns) {
        biomeStorage(columns).setBlock(index, id);
        if (this.biomeEdits == null) this.biomeEdits = new BitSet(DENSE_BIOME_CELLS);
        this.biomeEdits.set(index);
    }

    // Java 名无法区分部分基岩版群系。只保存有损区间的起点、终点（不含）和原 ID。
    // Some Bedrock IDs share a Java name. Store only lossy runs as start, exclusive end, ID.
    int[] collectUnmappedBiomes(byte[] columns) {
        if (this.noiseBiomes != null && this.biomeEdits == null) return EMPTY_LAYER;
        var ranges = new it.unimi.dsi.fastutil.ints.IntArrayList();
        int step = this.biomeStorage == null ? 16 : 1;
        for (int start = 0; start < DENSE_BIOME_CELLS;) {
            int id = biomeIdAt(start, columns);
            int end = start + step;
            while (end < DENSE_BIOME_CELLS && biomeIdAt(end, columns) == id) end += step;
            if (biomeId(biomeName(id)) != id) {
                ranges.add(start);
                ranges.add(end);
                ranges.add(id);
            }
            start = end;
        }
        return ranges.toIntArray();
    }

    private int biomeIdAt(int index, byte[] columns) {
        return this.biomeStorage == null ? columns[index >> 4] & 255 : this.biomeStorage.getBlock(index);
    }

    void restoreUnmappedBiomes(int[] ranges, byte[] columns) {
        int lastEnd = 0;
        for (int i = 0; i + 2 < ranges.length; i += 3) {
            int start = ranges[i], end = ranges[i + 1];
            if (start < lastEnd || start >= end || end > DENSE_BIOME_CELLS) continue;
            for (int cell = start; cell < end; cell++) {
                setBiomeCell(cell, ranges[i + 2], columns);
            }
            lastEnd = end;
        }
    }

    static String[] changedBiomes(byte[] columns, byte[] original) {
        if (original == null || Arrays.equals(columns, original)) {
            return null;
        }
        String[] changes = new String[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (columns[i] != original[i]) {
                changes[i] = biomeName(columns[i] & 255);
            }
        }
        return changes;
    }

    // Preserve Java's vertical variation and exact palette names outside explicitly changed columns.
    void writeChunkBiomes(CompoundTag tag, byte[] columns, String[] changes) {
        CompoundTag noise = this.noiseBiomes;
        CompoundTag dense = this.denseBiomes;
        if (noise == null) {
            int[] cells = new int[BIOME_CELLS];
            for (int i = 0; i < cells.length; i++) {
                cells[i] = columns[biomeColumn(centerCellIndex(i))] & 255;
            }
            noise = writeBiomes(cells);
            String[] names = new String[DENSE_BIOME_CELLS];
            for (int i = 0; i < 256; i++) {
                names[i] = biomeName(columns[biomeColumn(i)] & 255);
            }
            for (int i = 256; i < names.length; i += 256) {
                System.arraycopy(names, 0, names, i, 256);
            }
            dense = packBiomePalette(names, names.length);
        } else if (dense == null) {
            dense = expandBiomes(unpackBiomeNames(noise, BIOME_CELLS));
        }
        if (changes != null || this.biomeEdits != null) {
            dense = updateBiomes(dense, DENSE_BIOME_CELLS, changes);
            noise = updateBiomes(noise, BIOME_CELLS, changes);
        }
        tag.putCompound("noise_biomes", noise).putCompound("biomes", dense);
    }

    private CompoundTag updateBiomes(CompoundTag container, int count, String[] changes) {
        String[] names = unpackBiomeNames(container, count);
        for (int i = 0; i < count; i++) {
            int cell = count == BIOME_CELLS ? centerCellIndex(i) : i;
            int index = storageIndex(cell);
            int column = biomeColumn(cell);
            if (this.biomeEdits != null && this.biomeEdits.get(index)) {
                names[i] = biomeName(this.biomeStorage.getBlock(index));
            } else if (changes != null && changes[column] != null) {
                names[i] = changes[column];
            }
        }
        return packBiomePalette(names, count);
    }

    private static int biomeColumn(int index) {
        return ((index & 15) << 4) | ((index >> 4) & 15);
    }

    private static String[] unpackBiomeNames(CompoundTag container, int count) {
        ListTag<? extends Tag> palette = container.getList("palette");
        String[] names = new String[count];
        int bits = BitStorage.bitsFor(palette.size(), 1);
        BitStorage storage = palette.size() == 1 ? null : new BitStorage(bits, count, container.getLongArray("data"));
        for (int i = 0; i < count; i++) {
            int entry = storage == null ? 0 : storage.get(i);
            names[i] = entry < palette.size() && palette.get(entry) instanceof StringTag name
                    ? name.data : "minecraft:plains";
        }
        return names;
    }

    private static void readBiomeContainer(CompoundTag container, int[] out) {
        ListTag<? extends Tag> palette = container.getList("palette");
        int[] ids = new int[palette.size()];
        for (int i = 0; i < ids.length; i++) {
            // The vanilla codec writes names; a datapack may write a compound holder, which we
            // cannot resolve and therefore treat as plains instead of failing the whole chunk.
            Tag entry = palette.get(i);
            ids[i] = entry instanceof StringTag stringTag ? biomeId(stringTag.data) : 1;
        }
        if (palette.size() == 1) {
            Arrays.fill(out, ids[0]);
            return;
        }
        int bits = BitStorage.bitsFor(palette.size(), 1);
        int size = biomeSize(container);
        BitStorage storage = new BitStorage(bits, size, container.getLongArray("data"));
        boolean sampleCenters = size == DENSE_BIOME_CELLS && out.length == BIOME_CELLS;
        for (int cell = 0; cell < Math.min(size, out.length); cell++) {
            int entry = storage.get(sampleCenters ? centerCellIndex(cell) : cell);
            out[cell] = entry >= 0 && entry < ids.length ? ids[entry] : 1;
        }
    }

    /** Resolves a Java biome name to Nukkit's id, keeping plains when the name does not map. */
    private static int biomeId(String name) {
        if (name == null || name.isEmpty()) {
            return 1;
        }
        String javaName = name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
        String bedrockName = JeBiomeMapping.toBedrock(javaName);
        // Biome.getBiome only compares display names, which differ from the Bedrock identifiers for
        // legacy biomes ("swampland" vs "Swamp"); resolve by identifier instead.
        int id = bedrockName == null ? -1 : JeBiomeMapping.toNukkitId(bedrockName);
        return id < 0 ? 1 : id;
    }

    /** 每个噪声格取 4³ 方块的中心。<p>Sample the centre of each 4³ group for the noise palette. */
    private static int centerCellIndex(int cell) {
        int x = ((cell & 3) << 2) + 2;
        int z = (((cell >> 2) & 3) << 2) + 2;
        int y = ((cell >> 4) << 2) + 2;
        return (y << 8) | (z << 4) | x;
    }

    // ------------------------------------------------------------------
    // ChunkSection
    // ------------------------------------------------------------------

    @Override
    public int getY() {
        return this.y;
    }

    @Override
    public int getBlockId(int x, int y, int z) {
        return getBlockId(x, y, z, 0);
    }

    @Override
    public int getBlockId(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        return storage == null ? 0 : storage.getBlockState((x << 8) | (z << 4) | y).getLegacyId();
    }

    @Override
    public void setBlockId(int x, int y, int z, int id) {
        setBlockId(x, y, z, 0, id);
    }

    @Override
    public void setBlockId(int x, int y, int z, int layer, int id) {
        this.readLock.lock();
        int previous;
        try {
            StateBlockStorage storage = this.storageForLayer(layer);
            previous = storage == null ? 0 : storage.get((x << 8) | (z << 4) | y);
        } finally {
            this.readLock.unlock();
        }
        int fullId = (id << Block.DATA_BITS) | (previous & Block.DATA_MASK);
        this.setFullBlockId(x, y, z, layer, fullId);
    }

    @Override
    public boolean setFullBlockId(int x, int y, int z, int fullId) {
        return setFullBlockId(x, y, z, 0, fullId);
    }

    @Override
    public boolean setFullBlockId(int x, int y, int z, int layer, int fullId) {
        this.writeLock.lock();
        try {
            StateBlockStorage storage = this.storageForLayer(layer);
            if (storage == null) {
                if (fullId == 0) {
                    return false;
                }
                this.createLayer(layer);
                storage = this.storages[layer];
            }
            int index = (x << 8) | (z << 4) | y;
            if (storage.get(index) == fullId) {
                return false;
            }
            storage.set(x, y, z, fullId);
            return true;
        } finally {
            this.writeLock.unlock();
        }
    }

    @Override
    public int getBlockData(int x, int y, int z) {
        return getBlockData(x, y, z, 0);
    }

    @Override
    public int getBlockData(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        return storage == null ? 0 : storage.getBlockState((x << 8) | (z << 4) | y).getLegacyData();
    }

    @Override
    public void setBlockData(int x, int y, int z, int data) {
        setBlockData(x, y, z, 0, data);
    }

    @Override
    public void setBlockData(int x, int y, int z, int layer, int data) {
        this.writeLock.lock();
        try {
            StateBlockStorage storage = this.storageForLayer(layer);
            if (storage == null) {
                return;
            }
            int index = (x << 8) | (z << 4) | y;
            int previous = storage.get(index);
            int fullId = (previous & ~Block.DATA_MASK) | (data & Block.DATA_MASK);
            if (previous != fullId) {
                storage.set(x, y, z, fullId);
            }
        } finally {
            this.writeLock.unlock();
        }
    }

    @Override
    public int getFullBlock(int x, int y, int z) {
        return getFullBlock(x, y, z, 0);
    }

    @Override
    public int getFullBlock(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        return storage == null ? 0 : storage.get((x << 8) | (z << 4) | y);
    }

    @Override
    public boolean setBlock(int x, int y, int z, int blockId) {
        return setBlockAtLayer(x, y, z, 0, blockId, 0);
    }

    @Override
    public boolean setBlock(int x, int y, int z, int blockId, int meta) {
        return setBlockAtLayer(x, y, z, 0, blockId, meta);
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId) {
        return setBlockAtLayer(x, y, z, layer, blockId, 0);
    }

    @Override
    public boolean setBlockAtLayer(int x, int y, int z, int layer, int blockId, int meta) {
        return setFullBlockId(x, y, z, layer, (blockId << Block.DATA_BITS) | (meta & Block.DATA_MASK));
    }

    @Override
    public Block getAndSetBlock(int x, int y, int z, Block block) {
        return getAndSetBlock(x, y, z, 0, block);
    }

    @Override
    public Block getAndSetBlock(int x, int y, int z, int layer, Block block) {
        this.writeLock.lock();
        try {
            StateBlockStorage storage = this.storageForLayer(layer);
            if (storage == null) {
                if (block.getId() == 0) {
                    return Block.get(0);
                }
                this.createLayer(layer);
                storage = this.storages[layer];
            }
            int index = (x << 8) | (z << 4) | y;
            int previous = storage.get(index);
            storage.set(x, y, z, block.getFullId());
            return Block.fromFullId(previous);
        } finally {
            this.writeLock.unlock();
        }
    }

    boolean hasDisconnectedChorus() {
        StateBlockStorage storage = storageForLayer(0);
        if (storage == null || !storage.paletteMayContain(BlockID.CHORUS_PLANT)) return false;
        var disconnected = BlockStateMapping.get().getState(BlockID.CHORUS_PLANT, 0);
        for (int i = 0; i < BLOCK_CELLS; i++) {
            if (storage.getBlockState(i) == disconnected) return true;
        }
        return false;
    }

    @Nullable
    BlockStateSnapshot getBlockStateSnapshot(int x, int y, int z) {
        StateBlockStorage storage = this.storageForLayer(0);
        return storage == null ? null : storage.getBlockState(x, y, z);
    }

    @Override
    public int[] getBlockState(int x, int y, int z, int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        if (storage == null) {
            return new int[]{0, 0};
        }
        var state = storage.getBlockState((x << 8) | (z << 4) | y);
        return new int[]{state.getLegacyId(), state.getLegacyData()};
    }

    @Override
    public int getBlockSkyLight(int x, int y, int z) {
        this.skyLightLock.lock();
        try {
            if (this.skyLight == null) {
                if (!this.hasSkyLight) {
                    return 0;
                }
                this.skyLight = this.getSkyLightArray();
            }
            int sl = this.skyLight[(y << 7) | (z << 3) | (x >> 1)] & 0xff;
            return (x & 1) == 0 ? sl & 0x0f : sl >> 4;
        } finally {
            this.skyLightLock.unlock();
        }
    }

    @Override
    public void setBlockSkyLight(int x, int y, int z, int level) {
        this.skyLightLock.lock();
        try {
            if (this.skyLight == null) {
                if (this.hasSkyLight && level == 15) {
                    return;
                }
                this.skyLight = this.hasSkyLight ? filled(15) : new byte[2048];
            }
            int i = (y << 7) | (z << 3) | (x >> 1);
            int old = this.skyLight[i] & 0xff;
            this.skyLight[i] = (byte) ((x & 1) == 0 ? (old & 0xf0) | (level & 0x0f) : ((level & 0x0f) << 4) | (old & 0x0f));
            this.hasSkyLight = true;
        } finally {
            this.skyLightLock.unlock();
        }
    }

    @Override
    public int getBlockLight(int x, int y, int z) {
        if (this.blockLight == null && !this.hasBlockLight) {
            return 0;
        }
        this.blockLight = this.getLightArray();
        int l = this.blockLight[(y << 7) | (z << 3) | (x >> 1)] & 0xff;
        return (x & 1) == 0 ? l & 0x0f : l >> 4;
    }

    @Override
    public void setBlockLight(int x, int y, int z, int level) {
        if (this.blockLight == null) {
            if (this.hasBlockLight) {
                this.blockLight = this.getLightArray();
            } else if (level == 0) {
                return;
            } else {
                this.blockLight = new byte[2048];
            }
        }
        int i = (y << 7) | (z << 3) | (x >> 1);
        int old = this.blockLight[i] & 0xff;
        this.blockLight[i] = (byte) ((x & 1) == 0 ? (old & 0xf0) | (level & 0x0f) : ((level & 0x0f) << 4) | (old & 0x0f));
        this.hasBlockLight = true;
    }

    private static byte[] filled(int level) {
        byte[] data = new byte[2048];
        Arrays.fill(data, (byte) ((level << 4) | level));
        return data;
    }

    @Override
    public byte[] getSkyLightArray() {
        if (this.skyLight != null) {
            return this.skyLight.clone();
        }
        return this.hasSkyLight ? EmptyChunkSection.EMPTY_SKY_LIGHT_ARR.clone() : new byte[2048];
    }

    @Override
    public byte[] getLightArray() {
        if (this.blockLight != null) {
            return this.blockLight;
        }
        return this.hasBlockLight ? new byte[2048] : EmptyChunkSection.EMPTY_LIGHT_ARR;
    }

    @Override
    public byte[] getIdExtraArray(int layer) {
        return new byte[4096];
    }

    @Override
    public byte[] getIdArray(int layer) {
        this.readLock.lock();
        try {
            byte[] ids = new byte[4096];
            StateBlockStorage storage = this.storageForLayer(layer);
            if (storage == null) {
                return ids;
            }
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        ids[(y << 8) | (z << 4) | x] =
                                (byte) storage.getBlockState((x << 8) | (z << 4) | y).getLegacyId();
                    }
                }
            }
            return ids;
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public byte[] getIdArray() {
        return getIdArray(0);
    }

    @Override
    public byte[] getDataArray() {
        return getDataArray(0);
    }

    @Override
    public byte[] getDataArray(int layer) {
        this.readLock.lock();
        try {
            byte[] data = new byte[2048];
            StateBlockStorage storage = this.storageForLayer(layer);
            if (storage == null) {
                return data;
            }
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        int meta = storage.getBlockState((x << 8) | (z << 4) | y).getLegacyData() & 0x0f;
                        int index = (y << 8) | (z << 4) | x;
                        int byteIndex = index >> 1;
                        if ((index & 1) == 0) {
                            data[byteIndex] = (byte) ((data[byteIndex] & 0xf0) | meta);
                        } else {
                            data[byteIndex] = (byte) ((data[byteIndex] & 0x0f) | (meta << 4));
                        }
                    }
                }
            }
            return data;
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public byte[] getDataExtraArray(int layer) {
        return new byte[2048];
    }

    @Override
    public boolean isEmpty() {
        this.readLock.lock();
        try {
            for (StateBlockStorage storage : this.storages) {
                if (storage != null && !storage.isEmpty()) {
                    return false;
                }
            }
            return true;
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public boolean hasLayer(int layer) {
        StateBlockStorage storage = this.storageForLayer(layer);
        return storage != null && (layer == 0 || !storage.isEmpty());
    }

    @Override
    public byte[] getBytes(GameVersion gameVersion) {
        this.readLock.lock();
        try {
            byte[] ids = this.storages[0].getBlockIds();
            byte[] data = this.storages[0].getBlockData();
            byte[] merged = new byte[ids.length + data.length];
            System.arraycopy(ids, 0, merged, 0, ids.length);
            System.arraycopy(data, 0, merged, ids.length, data.length);
            if (gameVersion.getProtocol() < ProtocolInfo.v1_2_0) {
                ByteBuffer buffer = ByteBuffer.allocate(10240);
                byte[] sky = new byte[2048];
                byte[] block = new byte[2048];
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        int i = (x << 7) | (z << 3);
                        for (int y = 0; y < 16; y += 2) {
                            int b1 = this.getBlockSkyLight(x, y, z);
                            int b2 = this.getBlockSkyLight(x, y + 1, z);
                            sky[i | (y >> 1)] = (byte) ((b2 << 4) | b1);
                            b1 = this.getBlockLight(x, y, z);
                            b2 = this.getBlockLight(x, y + 1, z);
                            block[i | (y >> 1)] = (byte) ((b2 << 4) | b1);
                        }
                    }
                }
                return buffer.put(merged).put(sky).put(block).array();
            }
            return merged;
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public void writeTo(GameVersion gameVersion, BinaryStream stream, boolean antiXray) {
        this.readLock.lock();
        try {
            int layers = this.hasLayer(1) ? 2 : 1;
            if (gameVersion.getProtocol() >= ProtocolInfo.v1_19_80) {
                stream.putByte((byte) 9);
                stream.putByte((byte) layers);
                stream.putByte((byte) this.y);
            } else if (gameVersion.getProtocol() >= ProtocolInfo.v1_4_0) {
                stream.putByte((byte) 8);
                stream.putByte((byte) layers);
            } else {
                // 1.2.13 uses the single-layer paletted subchunk (format 1).
                stream.putByte((byte) 1);
                StateBlockStorage storage = this.storageForLayer(0);
                if (storage == null) {
                    storage = new StateBlockStorage();
                }
                storage.writeTo(gameVersion, stream, antiXray);
                return;
            }
            for (int i = 0; i < layers; i++) {
                this.storages[i].writeTo(gameVersion, stream, antiXray);
            }
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public CompoundTag toNBT() {
        return this.toNbt(JeBlockMapper.get(), null);
    }

    @Override
    public int getMaximumLayer() {
        return 1;
    }

    @Override
    public boolean compress() {
        this.writeLock.lock();
        try {
            int keep = this.storages.length;
            for (int i = this.storages.length - 1; i > 0; i--) {
                StateBlockStorage storage = this.storages[i];
                if (storage == null || storage.isEmpty()) {
                    keep = i;
                } else {
                    break;
                }
            }
            if (keep < this.storages.length) {
                this.storages = Arrays.copyOf(this.storages, keep);
            }
            for (StateBlockStorage storage : this.storages) {
                if (storage != null) {
                    storage.compress();
                }
            }
            return true;
        } finally {
            this.writeLock.unlock();
        }
    }

    @Override
    public ChunkSection copy() {
        this.readLock.lock();
        try {
            StateBlockStorage[] copy = new StateBlockStorage[this.storages.length];
            for (int i = 0; i < copy.length; i++) {
                copy[i] = this.storages[i] == null ? null : this.storages[i].copy();
            }
            this.skyLightLock.lock();
            try {
                ChunkSection result = new ChunkSection(this.y, copy,
                        this.blockLight == null ? null : this.blockLight.clone(),
                        this.skyLight == null ? null : this.skyLight.clone(),
                        this.hasBlockLight, this.hasSkyLight);
                result.denseBiomes = this.denseBiomes;
                result.noiseBiomes = this.noiseBiomes;
                result.biomeStorage = this.biomeStorage == null ? null : this.biomeStorage.copy();
                result.biomeEdits = this.biomeEdits == null ? null : (BitSet) this.biomeEdits.clone();
                return result;
            } finally {
                this.skyLightLock.unlock();
            }
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public boolean maybeHasLightSource() {
        this.readLock.lock();
        try {
            for (StateBlockStorage storage : this.storages) {
                if (storage != null && storage.maybeHasLightSource()) {
                    return true;
                }
            }
            return false;
        } finally {
            this.readLock.unlock();
        }
    }

    @Override
    public boolean mayContainBlockIds(IntSet blockIds) {
        this.readLock.lock();
        try {
            StateBlockStorage storage = this.storageForLayer(0);
            return storage != null && storage.mayContainBlockIds(blockIds);
        } finally {
            this.readLock.unlock();
        }
    }

    @Nullable
    private StateBlockStorage storageForLayer(int layer) {
        StateBlockStorage[] current = this.storages;
        return layer >= 0 && layer < current.length ? current[layer] : null;
    }

    private void createLayer(int layer) {
        StateBlockStorage[] current = this.storages;
        StateBlockStorage[] expanded = Arrays.copyOf(current, Math.max(current.length, layer + 1));
        for (int i = 0; i < expanded.length; i++) {
            if (expanded[i] == null) {
                expanded[i] = new StateBlockStorage();
            }
        }
        this.storages = expanded;
    }

    /** Light data helpers used by the chunk when it needs a uniform sky/block light value. */
    void fillSkyLight(int level) {
        this.skyLightLock.lock();
        try {
            this.skyLight = filled(level);
            this.hasSkyLight = level > 0;
        } finally {
            this.skyLightLock.unlock();
        }
    }

    void fillBlockLight(int level) {
        this.blockLight = filled(level);
        this.hasBlockLight = level > 0;
    }
}
