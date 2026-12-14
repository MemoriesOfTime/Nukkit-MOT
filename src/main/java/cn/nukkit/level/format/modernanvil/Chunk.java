package cn.nukkit.level.format.modernanvil;

import cn.nukkit.Player;
import cn.nukkit.Server;
import cn.nukkit.block.Block;
import cn.nukkit.blockentity.BlockEntity;
import cn.nukkit.entity.Entity;
import cn.nukkit.level.DimensionData;
import cn.nukkit.level.Level;
import cn.nukkit.level.format.LevelProvider;
import cn.nukkit.level.format.generic.BaseChunk;
import cn.nukkit.level.format.generic.BaseFullChunk;
import cn.nukkit.level.format.generic.EmptyChunkSection;
import cn.nukkit.level.format.modernanvil.mapping.BlockNeighborhood;
import cn.nukkit.level.format.modernanvil.mapping.JeBiomeMapping;
import cn.nukkit.level.format.modernanvil.mapping.JeBlockMapper;
import cn.nukkit.level.format.modernanvil.util.BitStorage;
import cn.nukkit.nbt.NBTIO;
import cn.nukkit.nbt.tag.CompoundTag;
import cn.nukkit.nbt.tag.ListTag;
import cn.nukkit.utils.BinaryStream;
import cn.nukkit.utils.Zlib;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteOrder;
import java.util.*;

/**
 * A chunk stored in the modern (1.18+) Java Edition anvil layout: root-level fields, per-section
 * {@code block_states} and {@code biomes} palettes, negative section coordinates.
 * <p>
 * 现代（1.18+）Java 版 anvil 区块：根级字段、每个 section 独立的 {@code block_states}/{@code biomes}
 * 调色板、支持负 section 坐标。
 * <p>
 * Nukkit-only data that this container cannot express (actor NBT in Nukkit's own shape, tile ticks,
 * the exact 2D biome array, extra block data) is preserved in a {@code NukkitData} sidecar compound.
 * Java Edition ignores unknown root tags, so the world stays loadable there, and Nukkit round-trips
 * its own data losslessly. This is a deliberate bootstrap: it is removed once native translations
 * exist for those subsystems.
 *
 * @author Nukkit-MOT
 */
public class Chunk extends BaseChunk {

    public static final int DATA_VERSION = 5136; // Minecraft 26.4
    public static final String SIDECAR = "NukkitData";

    private static final int HEIGHTMAP_BITS = 9;
    private static final int HEIGHTMAP_CELLS = 256;

    protected long inhabitedTime;
    protected boolean terrainPopulated;
    protected boolean terrainGenerated;
    /** Whether the stored light arrays are complete; Java recomputes them when this is false. */
    private boolean lightOn;

    private final boolean hasSkyLight;

    /**
     * Raw Java Edition actor/block-entity/tick NBT read from a pre-1.18 world. Kept verbatim in the
     * {@code NukkitData} sidecar: the shapes are Java Edition's, so Nukkit cannot turn them into live
     * objects yet, but they must not be dropped when the chunk is upgraded on save.
     * <p>
     * 从 1.18 以前的存档读到的 Java 版实体/方块实体/计划刻原始 NBT，原样存入 {@code NukkitData}
     * 侧车：这些是 Java 版结构，Nukkit 暂时无法转成活对象，但升级保存时不能丢失。
     */
    private List<CompoundTag> legacyEntities;
    private List<CompoundTag> legacyTiles;
    private List<CompoundTag> legacyTicks;
    private List<CompoundTag> legacyLiquidTicks;
    /** Pre-1.18 {@code Level.Structures}; kept in the sidecar, not promoted under a newer DataVersion. */
    private CompoundTag legacyStructures;

    /**
     * Root-level Java Edition data kept verbatim: block entities, scheduled ticks, actors and
     * structure starts. Nukkit does not translate it yet, so it is mirrored into the
     * {@code NukkitData} sidecar on save and written back to the Java Edition root.
     * <p>
     * 原样保留的 Java 版根级数据：方块实体、计划刻、实体与结构。Nukkit 暂不翻译，保存时镜像到
     * {@code NukkitData} 侧车，并写回 Java 版根级。
     */
    private List<CompoundTag> jeBlockEntities;
    private List<CompoundTag> jeBlockTicks;
    private List<CompoundTag> jeFluidTicks;
    private List<CompoundTag> jeEntities;
    private CompoundTag jeStructures;

    @Override
    public Chunk clone() {
        return (Chunk) super.clone();
    }

    @Override
    public Chunk cloneForChunkSending() {
        return (Chunk) super.cloneForChunkSending();
    }

    public Chunk(LevelProvider level) {
        this(level, null);
    }

    public Chunk(Class<? extends LevelProvider> providerClass) {
        this((LevelProvider) null, null);
        this.providerClass = providerClass;
    }

    public Chunk(Class<? extends LevelProvider> providerClass, CompoundTag nbt) {
        this((LevelProvider) null, nbt);
        this.providerClass = providerClass;
    }

    public Chunk(LevelProvider level, CompoundTag nbt) {
        this.provider = level;
        if (level != null) {
            this.providerClass = level.getClass();
        }

        DimensionData dimension = dimensionOf(level);
        int sectionCount = dimension.getHeight() >> 4;
        int sectionOffset = dimension.getSectionOffset();
        this.hasSkyLight = dimension.getDimensionId() == 0;

        this.sections = new cn.nukkit.level.format.ChunkSection[sectionCount];
        for (int i = 0; i < sectionCount; i++) {
            this.sections[i] = EmptyChunkSection.bySectionY(i - sectionOffset);
        }
        this.biomes = new byte[256];
        this.heightMap = new short[HEIGHTMAP_CELLS];

        if (nbt == null) {
            return;
        }
        this.readNbt(nbt, sectionOffset);
    }

    private static DimensionData dimensionOf(LevelProvider provider) {
        if (provider != null && provider.getLevel() != null) {
            return provider.getLevel().getDimensionData();
        }
        return DimensionData.LEGACY_DIMENSION;
    }

    public boolean hasSkyLight() {
        return this.hasSkyLight;
    }

    @Override
    public int getSectionOffset() {
        return dimensionOf(this.provider).getSectionOffset();
    }

    private void readNbt(CompoundTag nbt, int sectionOffset) {
        if (nbt.get("Level") instanceof CompoundTag legacyLevel) {
            this.readLegacyNbt(legacyLevel, sectionOffset);
            return;
        }
        this.setPosition(nbt.getInt("xPos"), nbt.getInt("zPos"));

        ListTag<CompoundTag> sectionTags = nbt.getList("sections", CompoundTag.class);
        JeBlockMapper mapper = JeBlockMapper.get();
        int[] biomeCells = new int[ChunkSection.BIOME_CELLS];
        int[][] sectionBiomes = new int[this.sections.length][];
        for (CompoundTag sectionTag : sectionTags.getAll()) {
            int sectionY = sectionTag.getByte("Y");
            int index = sectionY + sectionOffset;
            if (index < 0 || index >= this.sections.length) {
                continue;
            }
            ChunkSection section = ChunkSection.fromNbt(sectionTag, mapper, this.hasSkyLight, biomeCells);
            this.sections[index] = section;
            sectionBiomes[index] = biomeCells.clone();
        }

        this.heightMap = readHeightmap(nbt.getCompound("Heightmaps"));
        Arrays.fill(this.biomes, (byte) 1);
        this.readBiomes2d(sectionBiomes, sectionOffset);

        CompoundTag sidecar = nbt.getCompound(SIDECAR);
        // Read the Java root first: a sidecar written by an older Nukkit, or one that survived an
        // external Java edit, must not hide newer root data. readSidecar overrides when it has data.
        this.jeBlockEntities = copyList(nbt.getList("block_entities", CompoundTag.class));
        this.jeBlockTicks = copyList(nbt.getList("block_ticks", CompoundTag.class));
        this.jeFluidTicks = copyList(nbt.getList("fluid_ticks", CompoundTag.class));
        this.jeEntities = copyList(nbt.getList("entities", CompoundTag.class));
        CompoundTag structures = nbt.getCompound("structures");
        this.jeStructures = structures.getTags().isEmpty() ? null : structures;
        this.lightOn = nbt.getByte("isLightOn") != 0;
        if (!sidecar.getTags().isEmpty()) {
            this.readSidecar(sidecar);
        } else {
            String status = nbt.containsString("status") ? nbt.getString("status") : nbt.getString("Status");
            // Chunks below "terrain" have no blocks yet; Nukkit must generate them instead of
            // treating the protochunk as a finished one.
            this.terrainGenerated = hasTerrain(status);
            this.terrainPopulated = "minecraft:full".equals(status) || "full".equals(status);
            // Java Edition only sets isLightOn when the stored arrays are complete; trusting it
            // avoids relighting and rewriting every imported chunk on first load.
            this.lightPopulated = this.lightOn;
        }
        this.inhabitedTime = nbt.getLong("InhabitedTime");
    }

    /** Whether a Java Edition chunk status already contains terrain blocks. */
    private static boolean hasTerrain(String status) {
        if (status == null || status.isEmpty()) {
            return true; // no status field: assume the chunk is complete
        }
        return switch (status) {
            case "minecraft:empty", "minecraft:structure_starts", "minecraft:structure_references",
                 "minecraft:noise_biomes", "minecraft:biomes" -> false;
            default -> true;
        };
    }

    /**
     * Reads the pre-1.18 chunk layout: everything lives under a {@code Level} compound, sections are
     * {@code Palette}/{@code BlockStates}, biomes are a 1024-entry 3D array. The chunk is upgraded to
     * the root-level layout on the next save.
     * <p>
     * 读取 1.18 之前的区块结构：数据都在 {@code Level} 下，section 用 {@code Palette}/{@code BlockStates}，
     * 生物群系是 1024 项的三维数组；下次保存时升级为根级结构。
     */
    private void readLegacyNbt(CompoundTag level, int sectionOffset) {
        this.setPosition(level.getInt("xPos"), level.getInt("zPos"));
        int minY = -sectionOffset << 4;
        JeBlockMapper mapper = JeBlockMapper.get();

        int[] biomeCells = new int[ChunkSection.BIOME_CELLS];
        ListTag<CompoundTag> sectionTags = level.getList("Sections", CompoundTag.class);
        boolean anySection = false;
        for (CompoundTag sectionTag : sectionTags.getAll()) {
            int sectionY = sectionTag.getByte("Y");
            int index = sectionY + sectionOffset;
            if (index < 0 || index >= this.sections.length) {
                continue;
            }
            this.sections[index] = ChunkSection.fromLegacyNbt(sectionTag, mapper, this.hasSkyLight, biomeCells);
            anySection = true;
        }

        int[] legacyHeight = intArray(level.get("HeightMap"));
        this.heightMap = legacyHeight != null
                ? readLegacyHeightmap(legacyHeight, minY)
                // 1.14 replaced Level.HeightMap with Level.Heightmaps (9-bit long arrays).
                : readLegacyHeightmaps(level.getCompound("Heightmaps"), minY);
        Arrays.fill(this.biomes, (byte) 1);
        // 1.13+ writes a 1024-entry int array; older layouts used a 256-byte array.
        this.readLegacyBiomes(intArray(level.get("Biomes")), byteArray(level.get("Biomes")), minY);

        this.legacyEntities = copyList(level.getList("Entities", CompoundTag.class));
        this.legacyTiles = copyList(level.getList("TileEntities", CompoundTag.class));
        this.legacyTicks = copyList(level.getList("TileTicks", CompoundTag.class));
        this.legacyLiquidTicks = copyList(level.getList("LiquidTicks", CompoundTag.class));

        CompoundTag legacyStructures = level.getCompound("Structures");
        // Keep the pre-1.18 shape in the sidecar: its NBT schema is older than the DataVersion we
        // write, and publishing it as root structures would skip all 1.13→1.18 datafixers.
        this.legacyStructures = legacyStructures.getTags().isEmpty() ? null : legacyStructures;

        String status = level.getString("Status");
        this.terrainGenerated = anySection;
        this.terrainPopulated = "minecraft:full".equals(status) || "full".equals(status)
                || level.getBoolean("TerrainPopulated");
        this.lightPopulated = level.getBoolean("LightPopulated");
        this.inhabitedTime = level.getLong("InhabitedTime");
    }

    private static int[] intArray(cn.nukkit.nbt.tag.Tag tag) {
        return tag instanceof cn.nukkit.nbt.tag.IntArrayTag array ? array.data : null;
    }

    private static byte[] byteArray(cn.nukkit.nbt.tag.Tag tag) {
        return tag instanceof cn.nukkit.nbt.tag.ByteArrayTag array ? array.data : null;
    }

    private static List<CompoundTag> copyList(ListTag<CompoundTag> list) {
        if (list == null || list.size() == 0) {
            return null;
        }
        return new ArrayList<>(list.getAll());
    }

    private static ListTag<CompoundTag> preservedList(String name, List<CompoundTag> source) {
        ListTag<CompoundTag> list = new ListTag<>(name);
        if (source != null) {
            list.setAll(source);
        }
        return list;
    }

    /**
     * Java Edition block entities whose position Nukkit resolved to air are left out of the root tag
     * because Java Edition discards them on load as well; the originals stay in the sidecar.
     * <p>
     * 位置解析为空气的 Java 版方块实体不写回根级（Java 版加载时同样会丢弃），原始数据仍留在侧车。
     */
    private ListTag<CompoundTag> collectBlockEntities(List<CompoundTag> source) {
        ListTag<CompoundTag> list = new ListTag<>("block_entities");
        if (source == null) {
            return list;
        }
        DimensionData dimension = dimensionOf(this.provider);
        int minY = dimension.getMinHeight();
        int maxY = dimension.getMaxHeight();
        // A live Nukkit block entity owns its position; writing the stored Java entry as well would
        // resurrect old contents or duplicate the block entity after the player replaced the block.
        Set<Long> livePositions = new HashSet<>();
        for (BlockEntity blockEntity : this.getBlockEntities().values()) {
            livePositions.add(Level.blockHash(blockEntity.getFloorX(), blockEntity.getFloorY(), blockEntity.getFloorZ()));
        }
        List<CompoundTag> kept = new ArrayList<>(source.size());
        for (CompoundTag tag : source) {
            if (!tag.containsInt("x") || !tag.containsInt("y") || !tag.containsInt("z")) {
                continue;
            }
            int x = tag.getInt("x");
            int y = tag.getInt("y");
            int z = tag.getInt("z");
            // BaseChunk.getBlockId indexes sections directly, so negative y would throw instead of
            // clamping; block entities from another dimension must be dropped before the lookup.
            if (y < minY || y > maxY) {
                continue;
            }
            if (livePositions.contains(Level.blockHash(x, y, z))) {
                continue;
            }
            if (this.getBlockId(x & 15, y, z & 15) == 0) {
                continue;
            }
            kept.add(tag);
        }
        list.setAll(kept);
        return list;
    }

    /**
     * Pre-1.18 heightmaps store absolute {@code y + 1}; Nukkit stores the same value relative to the
     * dimension floor. Both index a column as {@code x + z * 16}.
     */
    static short[] readLegacyHeightmap(int[] legacy, int minY) {
        short[] map = new short[HEIGHTMAP_CELLS];
        if (legacy == null || legacy.length != HEIGHTMAP_CELLS) {
            return map;
        }
        for (int i = 0; i < HEIGHTMAP_CELLS; i++) {
            int value = legacy[i] - minY;
            map[i] = (short) Math.max(0, Math.min(65535, value));
        }
        return map;
    }

    /**
     * 1.14–1.17 heightmaps: 9-bit long arrays under {@code Level.Heightmaps}. 1.14/1.15 still span
     * long boundaries, 1.16/1.17 do not; the array length tells them apart.
     * <p>
     * 1.14–1.17 的高度图：{@code Level.Heightmaps} 下的 9 位 long 数组。1.14/1.15 跨 long，
     * 1.16/1.17 不跨，用数组长度区分。
     */
    static short[] readLegacyHeightmaps(CompoundTag heightmaps, int minY) {
        short[] map = new short[HEIGHTMAP_CELLS];
        if (heightmaps == null || heightmaps.getTags().isEmpty()) {
            return map;
        }
        long[] data = heightmaps.getLongArray("MOTION_BLOCKING");
        int packedLength = BitStorage.length(HEIGHTMAP_BITS, HEIGHTMAP_CELLS);
        int spannedLength = (HEIGHTMAP_CELLS * HEIGHTMAP_BITS + 63) / 64;
        if (data.length != packedLength && data.length != spannedLength) {
            data = heightmaps.getLongArray("WORLD_SURFACE");
        }
        BitStorage storage = data.length == packedLength
                ? new BitStorage(HEIGHTMAP_BITS, HEIGHTMAP_CELLS, data) : null;
        if (storage == null && data.length != spannedLength) {
            return map;
        }
        for (int i = 0; i < HEIGHTMAP_CELLS; i++) {
            int value = storage != null ? storage.get(i)
                    : BitStorage.unpackSpanned(data, HEIGHTMAP_BITS, i);
            map[i] = (short) Math.max(0, Math.min(65535, value - minY));
        }
        return map;
    }

    private void readLegacyBiomes(int[] biomes3d, byte[] biomes2d, int minY) {
        if (biomes3d != null && biomes3d.length == 1024) {
            // 4x4x4 cells indexed (y << 4) | (z << 2) | x. Sample the cell at the column's surface
            // height instead of the world floor; the legacy biome array is y=0 based.
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    // Nukkit's heightMap and biomes arrays use different index orders: heightMap is
                    // (z << 4) | x, biomes is (x << 4) | z.
                    // Nukkit 的 heightMap 与 biomes 索引顺序不同：heightMap 是 (z << 4) | x，biomes 是 (x << 4) | z。
                    int height = (this.heightMap[(z << 4) | x] & 0xFFFF) + minY;
                    int cellY = Math.min(Math.max(height >> 2, 0), 63);
                    int cell = (cellY << 4) | ((z >> 2) << 2) | (x >> 2);
                    this.biomes[(x << 4) | z] = (byte) legacyBiomeId(biomes3d[cell]);
                }
            }
            return;
        }
        if (biomes3d != null && biomes3d.length == 256) {
            // 1.13 stores columns as (z << 4) | x; Nukkit indexes them as (x << 4) | z.
            for (int i = 0; i < 256; i++) {
                this.biomes[((i & 0x0f) << 4) | ((i >> 4) & 0x0f)] = (byte) legacyBiomeId(biomes3d[i]);
            }
            return;
        }
        if (biomes2d != null && biomes2d.length == 256) {
            for (int i = 0; i < 256; i++) {
                this.biomes[((i & 0x0f) << 4) | ((i >> 4) & 0x0f)] = (byte) legacyBiomeId(biomes2d[i] & 0xFF);
            }
        }
    }

    /** Java 1.13–1.17 numeric biome id to Nukkit's Bedrock id, plains when there is no equivalent. */
    private static int legacyBiomeId(int javaId) {
        int bedrockId = JeBiomeMapping.fromLegacyId(javaId);
        return bedrockId < 0 ? 1 : bedrockId;
    }

    private void readBiomes2d(int[][] sectionBiomes, int sectionOffset) {
        // Java Edition stores biomes per 4x4x4 cell; Nukkit's 2D array keeps one value per column.
        // Sample the section that contains the column's surface, not one fixed Y: 1.18+ has
        // underground biomes (lush caves, deep dark) that would otherwise win.
        int fallback = sectionOffset;
        if (fallback < 0 || fallback >= sectionBiomes.length || sectionBiomes[fallback] == null) {
            fallback = -1;
            for (int i = 0; i < sectionBiomes.length; i++) {
                if (sectionBiomes[i] != null) {
                    fallback = i;
                    break;
                }
            }
        }
        if (fallback == -1) {
            return;
        }
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int height = this.heightMap[(z << 4) | x] & 0xFFFF;
                int section = height >> 4;
                int[] cells = section >= 0 && section < sectionBiomes.length
                        ? sectionBiomes[section] : null;
                if (cells == null) {
                    cells = sectionBiomes[fallback];
                }
                int cell = (((height >> 2) & 0x3) << 4) | ((z >> 2) << 2) | (x >> 2);
                this.biomes[(x << 4) | z] = (byte) cells[cell];
            }
        }
    }

    private void readSidecar(CompoundTag sidecar) {
        byte[] storedBiomes = sidecar.getByteArray("Biomes");
        if (storedBiomes.length == 256) {
            this.biomes = storedBiomes.clone();
        }
        this.extraData = null;
        byte[] extra = sidecar.getByteArray("ExtraData");
        if (extra.length > 0) {
            BinaryStream stream = new BinaryStream(extra);
            var map = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
            int count = stream.getInt();
            for (int i = 0; i < count; i++) {
                map.put(stream.getInt(), stream.getShort());
            }
            if (!map.isEmpty()) {
                this.extraData = map;
            }
        }
        ListTag<CompoundTag> entities = sidecar.getList("Entities", CompoundTag.class);
        this.NBTentities = entities.size() == 0 ? null : new ArrayList<>(entities.getAll());
        ListTag<CompoundTag> tiles = sidecar.getList("TileEntities", CompoundTag.class);
        this.NBTtiles = tiles.size() == 0 ? null : new ArrayList<>(tiles.getAll());
        ListTag<CompoundTag> ticks = sidecar.getList("TileTicks", CompoundTag.class);
        if (ticks.size() > 0 && ticks.size() < 10000) {
            this.pendingBlockUpdates = parseTileTicks(ticks);
        }
        this.legacyEntities = copyList(sidecar.getList("LegacyEntities", CompoundTag.class));
        this.legacyTiles = copyList(sidecar.getList("LegacyTiles", CompoundTag.class));
        this.legacyTicks = copyList(sidecar.getList("LegacyTicks", CompoundTag.class));
        this.legacyLiquidTicks = copyList(sidecar.getList("LegacyLiquidTicks", CompoundTag.class));
        CompoundTag sidecarLegacyStructures = sidecar.getCompound("LegacyStructures");
        if (!sidecarLegacyStructures.getTags().isEmpty()) {
            this.legacyStructures = sidecarLegacyStructures;
        }
        // Only override the Java root data when the sidecar actually carries it; an older sidecar
        // without these lists must not erase block entities read from the root.
        List<CompoundTag> sidecarBlockEntities = copyList(sidecar.getList("JeBlockEntities", CompoundTag.class));
        if (sidecarBlockEntities != null) {
            this.jeBlockEntities = sidecarBlockEntities;
        }
        List<CompoundTag> sidecarBlockTicks = copyList(sidecar.getList("JeBlockTicks", CompoundTag.class));
        if (sidecarBlockTicks != null) {
            this.jeBlockTicks = sidecarBlockTicks;
        }
        List<CompoundTag> sidecarFluidTicks = copyList(sidecar.getList("JeFluidTicks", CompoundTag.class));
        if (sidecarFluidTicks != null) {
            this.jeFluidTicks = sidecarFluidTicks;
        }
        List<CompoundTag> sidecarEntities = copyList(sidecar.getList("JeEntities", CompoundTag.class));
        if (sidecarEntities != null) {
            this.jeEntities = sidecarEntities;
        }
        CompoundTag sidecarStructures = sidecar.getCompound("JeStructures");
        if (!sidecarStructures.getTags().isEmpty()) {
            this.jeStructures = sidecarStructures;
        }
        ListTag<CompoundTag> extraLayers = sidecar.getList("ExtraLayers", CompoundTag.class);
        if (extraLayers.size() > 0) {
            int sectionOffset = this.getSectionOffset();
            for (CompoundTag entry : extraLayers.getAll()) {
                int index = entry.getByte("Y") + sectionOffset;
                if (index < 0 || index >= this.sections.length) {
                    continue;
                }
                if (!(this.sections[index] instanceof ChunkSection anvilSection)) {
                    continue;
                }
                int[] cells = entry.getIntArray("Cells");
                for (int i = 0; i + 1 < cells.length; i += 2) {
                    anvilSection.restoreSecondLayer(cells[i], cells[i + 1]);
                }
            }
        }
        this.terrainPopulated = sidecar.getBoolean("TerrainPopulated");
        this.terrainGenerated = sidecar.getBoolean("TerrainGenerated");
        this.lightPopulated = sidecar.getBoolean("LightPopulated");
    }

    private static List<BaseFullChunk.PendingBlockUpdate> parseTileTicks(ListTag<CompoundTag> ticks) {
        List<BaseFullChunk.PendingBlockUpdate> pending = new ArrayList<>();
        for (CompoundTag entry : ticks.getAll()) {
            String name = entry.getString("i");
            Block block;
            try {
                Class<?> clazz = Class.forName("cn.nukkit.block." + name);
                block = (Block) clazz.getDeclaredConstructor().newInstance();
            } catch (Throwable e) {
                continue;
            }
            pending.add(new BaseFullChunk.PendingBlockUpdate(block, entry.getInt("x"), entry.getInt("y"),
                    entry.getInt("z"), 0, entry.getInt("t"), entry.getInt("p")));
        }
        return pending.isEmpty() ? null : pending;
    }

    static short[] readHeightmap(CompoundTag heightmaps) {
        short[] map = new short[HEIGHTMAP_CELLS];
        Arrays.fill(map, (short) 0);
        if (heightmaps == null || heightmaps.getTags().isEmpty()) {
            return map;
        }
        long[] data = heightmaps.getLongArray("MOTION_BLOCKING");
        if (data.length != BitStorage.length(HEIGHTMAP_BITS, HEIGHTMAP_CELLS)) {
            data = heightmaps.getLongArray("WORLD_SURFACE");
        }
        if (data.length != BitStorage.length(HEIGHTMAP_BITS, HEIGHTMAP_CELLS)) {
            return map;
        }
        // Both Java Edition and Nukkit index a column as x + z * 16, so no transposition is needed.
        BitStorage storage = new BitStorage(HEIGHTMAP_BITS, HEIGHTMAP_CELLS, data);
        for (int i = 0; i < HEIGHTMAP_CELLS; i++) {
            map[i] = (short) storage.get(i);
        }
        return map;
    }

    static long[] writeHeightmap(short[] heightMap) {
        BitStorage storage = new BitStorage(HEIGHTMAP_BITS, HEIGHTMAP_CELLS);
        for (int i = 0; i < HEIGHTMAP_CELLS; i++) {
            int value = heightMap[i] & 0xFFFF;
            if (value > 511) {
                value = 511;
            }
            storage.set(i, value);
        }
        return storage.getData();
    }

    @Override
    protected void setInternalSection(float fY, cn.nukkit.level.format.ChunkSection section) {
        super.setInternalSection(fY, section);
        if (section instanceof ChunkSection anvilSection) {
            anvilSection.hasSkyLight = this.hasSkyLight;
        }
    }

    @Override
    public boolean isPopulated() {
        return this.terrainPopulated;
    }

    @Override
    public void setPopulated() {
        this.setPopulated(true);
    }

    @Override
    public void setPopulated(boolean value) {
        if (value != this.terrainPopulated) {
            this.terrainPopulated = value;
            setChanged();
        }
    }

    @Override
    public boolean isGenerated() {
        return this.terrainGenerated || this.terrainPopulated;
    }

    @Override
    public void setGenerated() {
        this.setGenerated(true);
    }

    @Override
    public void setGenerated(boolean value) {
        if (this.terrainGenerated != value) {
            this.terrainGenerated = value;
            setChanged();
        }
    }

    @Override
    public int[] getBiomeColorArray() {
        return new int[0];
    }

    public CompoundTag getNBT() {
        CompoundTag tag = new CompoundTag();
        tag.putInt("DataVersion", DATA_VERSION);
        tag.putInt("xPos", this.getX());
        tag.putInt("zPos", this.getZ());
        return tag;
    }

    public static Chunk fromBinary(byte[] data, LevelProvider provider) {
        try {
            CompoundTag chunk = NBTIO.read(new ByteArrayInputStream(Zlib.inflate(data)), ByteOrder.BIG_ENDIAN);
            if (chunk == null || chunk.getTags().isEmpty()) {
                return null;
            }
            return new Chunk(provider, chunk);
        } catch (Exception e) {
            Server.getInstance().getLogger().logException(e);
            return null;
        }
    }

    public static Chunk fromFastBinary(byte[] data, LevelProvider provider) {
        try {
            CompoundTag chunk = NBTIO.read(new DataInputStream(new ByteArrayInputStream(data)), ByteOrder.BIG_ENDIAN);
            if (chunk == null || chunk.getTags().isEmpty()) {
                return null;
            }
            return new Chunk(provider, chunk);
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public byte[] toBinary() {
        try {
            return Zlib.deflate(NBTIO.write(this.buildNbt(), ByteOrder.BIG_ENDIAN),
                    Server.getInstance().chunkCompressionLevel);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public byte[] toFastBinary() {
        try {
            return NBTIO.write(this.buildNbt(), ByteOrder.BIG_ENDIAN);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private CompoundTag buildNbt() {
        CompoundTag root = new CompoundTag();
        root.putInt("DataVersion", DATA_VERSION);
        root.putInt("xPos", this.getX());
        root.putInt("zPos", this.getZ());
        int sectionOffset = this.getSectionOffset();
        int minSectionY = -sectionOffset;
        root.putInt("yPos", minSectionY);
        root.putString("status", this.isGenerated() ? "minecraft:full" : "minecraft:empty");
        root.putLong("LastUpdate", 0L);
        root.putLong("InhabitedTime", this.inhabitedTime);
        root.putByte("isLightOn", (byte) (this.lightOn ? 1 : 0));

        ListTag<CompoundTag> sectionsTag = new ListTag<>("sections");
        JeBlockMapper mapper = JeBlockMapper.get();
        int[] biomeCells = new int[ChunkSection.BIOME_CELLS];
        BlockNeighborhood neighborhood = this::neighborFullId;
        for (int i = 0; i < this.sections.length; i++) {
            cn.nukkit.level.format.ChunkSection section = this.sections[i];
            if (section == null || section instanceof EmptyChunkSection) {
                continue;
            }
            if (!(section instanceof ChunkSection anvilSection)) {
                continue;
            }
            this.collectSectionBiomes(i - sectionOffset, biomeCells);
            sectionsTag.add(anvilSection.toNbt(mapper, biomeCells, neighborhood, DATA_VERSION));
        }
        root.putList(sectionsTag);

        CompoundTag heightmaps = new CompoundTag();
        long[] heightmap = writeHeightmap(this.heightMap);
        // Nukkit keeps one heightmap; publish it under both types Java Edition reads.
        heightmaps.putLongArray("MOTION_BLOCKING", heightmap);
        heightmaps.putLongArray("WORLD_SURFACE", heightmap);
        root.putCompound("Heightmaps", heightmaps);

        root.putList(preservedList("entities", this.jeEntities));
        root.putList(this.collectBlockEntities(this.jeBlockEntities));
        root.putList(preservedList("block_ticks", this.jeBlockTicks));
        root.putList(preservedList("fluid_ticks", this.jeFluidTicks));
        root.putList(new ListTag<CompoundTag>("PostProcessing"));
        if (this.jeStructures != null) {
            root.putCompound("structures", this.jeStructures);
        }

        root.putCompound(SIDECAR, this.buildSidecar());
        return root;
    }

    /**
     * Neighbour lookup for the shape properties Java Edition stores but Bedrock derives on the
     * client. Cells inside this chunk always resolve; cells in other chunks only when that chunk is
     * already loaded and this runs on the main thread, because save threads must not walk other
     * chunks' live state.
     * <p>
     * 给 Java 版独有形状属性用的邻居查询：区块内的格子总能读到；区块外只在目标区块已加载、
     * 且当前是主线程时读取（保存线程不去动别的区块的运行时状态）。
     */
    private int neighborFullId(int localX, int worldY, int localZ) {
        int sectionOffset = this.getSectionOffset();
        int minY = -sectionOffset << 4;
        int maxY = minY + this.sections.length * 16 - 1;
        if (worldY < minY || worldY > maxY) {
            return 0;
        }
        if (localX >= 0 && localX < 16 && localZ >= 0 && localZ < 16) {
            int index = (worldY >> 4) + sectionOffset;
            if (index < 0 || index >= this.sections.length) {
                return 0;
            }
            cn.nukkit.level.format.ChunkSection section = this.sections[index];
            if (section instanceof ChunkSection anvilSection) {
                return anvilSection.getFullBlock(localX, worldY & 0x0f, localZ, 0);
            }
            return 0;
        }
        if (this.provider == null) {
            return -1;
        }
        cn.nukkit.level.Level level = this.provider.getLevel();
        if (level == null || level.getServer() == null || !level.getServer().isPrimaryThread()) {
            return -1;
        }
        int worldX = (this.getX() << 4) + localX;
        int worldZ = (this.getZ() << 4) + localZ;
        cn.nukkit.level.format.FullChunk other = level.getChunkIfLoaded(worldX >> 4, worldZ >> 4);
        if (other == null) {
            return -1;
        }
        return other.getFullBlock(worldX & 0x0f, worldY, worldZ & 0x0f, 0);
    }

    private void collectSectionBiomes(int sectionY, int[] out) {
        // 4x4x4 cells: each cell samples the 2D biome under its column centre.
        for (int cellY = 0; cellY < 4; cellY++) {
            for (int cellZ = 0; cellZ < 4; cellZ++) {
                for (int cellX = 0; cellX < 4; cellX++) {
                    int x = (cellX << 2) + 2;
                    int z = (cellZ << 2) + 2;
                    out[(cellY << 4) | (cellZ << 2) | cellX] = this.biomes[(x << 4) | z] & 0xFF;
                }
            }
        }
    }

    private CompoundTag buildSidecar() {
        CompoundTag sidecar = new CompoundTag();
        sidecar.putByteArray("Biomes", this.getBiomeIdArray());
        sidecar.putBoolean("TerrainPopulated", this.terrainPopulated);
        sidecar.putBoolean("TerrainGenerated", this.terrainGenerated);
        sidecar.putBoolean("LightPopulated", this.lightPopulated);

        var extraData = this.getBlockExtraDataArray();
        if (!extraData.isEmpty()) {
            BinaryStream stream = new BinaryStream(4 + extraData.size() * 6);
            stream.putInt(extraData.size());
            for (var entry : extraData.entrySet()) {
                stream.putInt(entry.getKey());
                stream.putShort(entry.getValue());
            }
            sidecar.putByteArray("ExtraData", stream.getBuffer());
        }

        // Bedrock allows any block in a section's second layer; Java Edition only models water.
        // Whatever the palette cannot express is parked here so a Nukkit round trip keeps it.
        ListTag<CompoundTag> extraLayers = new ListTag<>("ExtraLayers");
        JeBlockMapper layerMapper = JeBlockMapper.get();
        int sectionOffset = this.getSectionOffset();
        for (int i = 0; i < this.sections.length; i++) {
            if (this.sections[i] instanceof ChunkSection anvilSection) {
                int[] cells = anvilSection.collectUnmappedSecondLayer(layerMapper);
                if (cells.length > 0) {
                    extraLayers.add(new CompoundTag()
                            .putByte("Y", (byte) (i - sectionOffset))
                            .putIntArray("Cells", cells));
                }
            }
        }
        if (extraLayers.size() > 0) {
            sidecar.putList(extraLayers);
        }

        ListTag<CompoundTag> entities = new ListTag<>("Entities");
        for (Entity entity : this.getEntities().values()) {
            if (!(entity instanceof Player) && !entity.closed && entity.canBeSavedWithChunk()) {
                entity.saveNBT();
                entities.add(entity.namedTag);
            }
        }
        for (CompoundTag preserved : this.getPreservedEntityNbt()) {
            entities.add(preserved);
        }
        sidecar.putList(entities);

        ListTag<CompoundTag> tiles = new ListTag<>("TileEntities");
        for (BlockEntity blockEntity : this.getBlockEntities().values()) {
            if (!blockEntity.closed) {
                blockEntity.saveNBT();
                tiles.add(blockEntity.namedTag);
            }
        }
        for (CompoundTag unknown : this.getUnknownTiles()) {
            tiles.add(unknown);
        }
        sidecar.putList(tiles);

        ListTag<CompoundTag> tileTicks = new ListTag<>("TileTicks");
        cn.nukkit.level.Level level = this.provider == null ? null : this.provider.getLevel();
        if (level != null) {
            var entries = level.getPendingBlockUpdates(this);
            if (entries != null) {
                long now = level.getCurrentTick();
                for (var entry : entries) {
                    tileTicks.add(new CompoundTag()
                            .putString("i", entry.block.getSaveId())
                            .putInt("x", entry.pos.getFloorX())
                            .putInt("y", entry.pos.getFloorY())
                            .putInt("z", entry.pos.getFloorZ())
                            .putInt("t", (int) (entry.delay - now))
                            .putInt("p", entry.priority));
                }
            }
        }
        var deferred = this.getDeferredBlockUpdates();
        if (deferred != null) {
            for (var entry : deferred) {
                tileTicks.add(new CompoundTag()
                        .putString("i", entry.getBlock().getSaveId())
                        .putInt("x", entry.getX())
                        .putInt("y", entry.getY())
                        .putInt("z", entry.getZ())
                        .putInt("t", entry.getDelay())
                        .putInt("p", entry.getPriority()));
            }
        }
        sidecar.putList(tileTicks);

        // Pre-1.18 actor NBT that has no Nukkit equivalent yet: preserve verbatim across save cycles.
        if (this.legacyEntities != null) {
            sidecar.putList(new ListTag<CompoundTag>("LegacyEntities", new ArrayList<>(this.legacyEntities)));
        }
        if (this.legacyTiles != null) {
            sidecar.putList(new ListTag<CompoundTag>("LegacyTiles", new ArrayList<>(this.legacyTiles)));
        }
        if (this.legacyTicks != null) {
            sidecar.putList(new ListTag<CompoundTag>("LegacyTicks", new ArrayList<>(this.legacyTicks)));
        }
        if (this.legacyLiquidTicks != null) {
            sidecar.putList(new ListTag<CompoundTag>("LegacyLiquidTicks", new ArrayList<>(this.legacyLiquidTicks)));
        }
        if (this.legacyStructures != null) {
            sidecar.putCompound("LegacyStructures", this.legacyStructures);
        }
        // Java Edition root-level data, kept apart from Nukkit's own entities/tiles/ticks above.
        if (this.jeBlockEntities != null) {
            sidecar.putList(preservedList("JeBlockEntities", this.jeBlockEntities));
        }
        if (this.jeBlockTicks != null) {
            sidecar.putList(preservedList("JeBlockTicks", this.jeBlockTicks));
        }
        if (this.jeFluidTicks != null) {
            sidecar.putList(preservedList("JeFluidTicks", this.jeFluidTicks));
        }
        if (this.jeEntities != null) {
            sidecar.putList(preservedList("JeEntities", this.jeEntities));
        }
        if (this.jeStructures != null) {
            sidecar.putCompound("JeStructures", this.jeStructures);
        }
        return sidecar;
    }

    @Override
    public boolean compress() {
        boolean result = super.compress();
        for (cn.nukkit.level.format.ChunkSection section : getSections()) {
            if (section instanceof ChunkSection anvilSection && !anvilSection.isEmpty()) {
                result |= anvilSection.compress();
            }
        }
        return result;
    }

    public static Chunk getEmptyChunk(int chunkX, int chunkZ) {
        return getEmptyChunk(chunkX, chunkZ, null);
    }

    public static Chunk getEmptyChunk(int chunkX, int chunkZ, LevelProvider provider) {
        try {
            Chunk chunk = provider != null ? new Chunk(provider, null) : new Chunk(ModernAnvil.class, null);
            chunk.setPosition(chunkX, chunkZ);
            chunk.inhabitedTime = 0;
            chunk.terrainGenerated = false;
            chunk.terrainPopulated = false;
            return chunk;
        } catch (Exception e) {
            return null;
        }
    }
}
